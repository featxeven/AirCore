package com.ftxeven.aircore.service.leaderboard;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.config.LeaderboardsConfig;
import com.ftxeven.aircore.config.LeaderboardsConfig.Leaderboard;
import com.ftxeven.aircore.config.LeaderboardsConfig.Source;
import com.ftxeven.aircore.database.query.PageResult;
import com.ftxeven.aircore.database.repository.PlayerRepository;
import com.ftxeven.aircore.model.Variable;
import com.ftxeven.aircore.service.player.BalanceService;
import com.ftxeven.aircore.service.player.ProfileService;
import com.ftxeven.aircore.service.player.SessionService;
import com.ftxeven.aircore.core.util.Scheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.stream.Stream;

// ranked lists, recomputed off-thread on their own interval and read from the last ranking
public final class LeaderboardService {

    // where variable boards get their rows. The variables module plugs itself in
    public interface VariableSource {

        // why the variable can't be ranked, null when it can
        @Nullable String rankingProblem(String variableId);

        CompletableFuture<List<Variable>> top(String variableId,
                                              boolean descending,
                                              int limit,
                                              double minValue);
    }

    // how long a refresh waits on the variables io thread, so a stuck query can't freeze a board
    private static final long RANK_TIMEOUT_SECONDS = 30L;

    private final Logger logger;
    private final ConfigManager configs;
    private final ProfileService profiles;
    private final BalanceService balances;
    private final SessionService sessions;

    private volatile @Nullable VariableSource variables;
    private volatile Map<String, Board> boards = Map.of();

    public LeaderboardService(Logger logger,
                              ConfigManager configs,
                              ProfileService profiles,
                              BalanceService balances,
                              SessionService sessions) {
        this.logger = logger;
        this.configs = configs;
        this.profiles = profiles;
        this.balances = balances;
        this.sessions = sessions;
    }

    // Lifecycle

    public void variables(VariableSource source) {
        this.variables = source;
    }

    public synchronized void load() {
        Map<String, Board> previous = boards;
        previous.values().forEach(Board::cancel);

        Map<String, Board> next = new HashMap<>();

        for (Leaderboard definition : configs.leaderboards().leaderboards().values()) {
            if (!usable(definition)) {
                continue;
            }

            Board old = previous.get(definition.id());
            Ranking carried = old != null && old.ranksLike(definition) ? old.ranking : Ranking.EMPTY;

            next.put(definition.id(), new Board(definition, carried));
        }

        boards = Map.copyOf(next);
        boards.values().forEach(this::schedule);
    }

    // Reads

    public Ranking ranking(String id) {
        Board board = boards.get(id);

        return board != null ? board.ranking : Ranking.EMPTY;
    }

    // Refreshing

    public CompletableFuture<Ranking> refresh(String id) {
        Board board = boards.get(id);

        return board != null
                ? recompute(board)
                : CompletableFuture.completedFuture(Ranking.EMPTY);
    }

    private void schedule(Board board) {
        board.task = Scheduler.runAsyncTimer(
                () -> recompute(board),
                1L,
                board.definition.refreshInterval(),
                TimeUnit.SECONDS);
    }

    private CompletableFuture<Ranking> recompute(Board board) {
        CompletableFuture<Ranking> fresh = new CompletableFuture<>();
        CompletableFuture<Ranking> inFlight = board.running.compareAndExchange(null, fresh);

        if (inFlight != null) {
            return inFlight;
        }

        Scheduler.runAsync(() -> {
            try {
                Ranking ranked = rank(board.definition);

                if (owns(board)) {
                    board.ranking = ranked;
                }
            } catch (RuntimeException failure) {
                if (owns(board)) {
                    logger.log(
                            Level.WARNING,
                            "Could not refresh leaderboard '" + board.definition.id() + "', keeping the previous ranking",
                            unwrap(failure));
                }
            } finally {
                board.running.set(null);
                fresh.complete(board.ranking);
            }
        });

        return fresh;
    }

    private boolean owns(Board board) {
        return boards.get(board.definition.id()) == board;
    }

    // Validation

    private boolean usable(Leaderboard board) {
        if (!(board.source() instanceof Source.Variable source)) {
            return true;
        }

        VariableSource provider = variables;
        String problem = provider != null
                ? provider.rankingProblem(source.id())
                : "the variables module is not loaded";

        if (problem == null) {
            return true;
        }

        logger.warning("Leaderboard '" + board.id() + "' in " + configs.leaderboards().fileName()
                + " uses variable '" + source.id() + "', but " + problem + ", skipping");
        return false;
    }

    // Ranking

    // blocks on storage, so never on a server thread
    private Ranking rank(Leaderboard board) {
        boolean descending = board.order() == LeaderboardsConfig.Order.DESC;

        Stream<Row> rows = switch (board.source()) {
            case Source.Balance ignored -> balances
                    .top(descending, board.maxEntries(), board.minValue())
                    .stream()
                    .map(row -> new Row(row.holder(), row.balance(), null));
            case Source.Playtime ignored -> sessions
                    .topPlaytimes(descending, board.maxEntries(), (long) Math.ceil(board.minValue()))
                    .stream()
                    .map(row -> new Row(row.holder(), row.seconds(), null));
            case Source.Variable source -> variableRows(source, board, descending);
        };

        List<Entry> entries = new ArrayList<>();
        rows.forEach(row -> entries.add(new Entry(
                entries.size() + 1,
                row.holder(),
                row.score(),
                row.value(),
                board.source())));

        return Ranking.of(entries);
    }

    private Stream<Row> variableRows(Source.Variable source,
                                     Leaderboard board,
                                     boolean descending) {
        VariableSource provider = variables;

        if (provider == null) {
            throw new IllegalStateException("Variables module is not loaded");
        }

        List<Variable> rows = provider.top(source.id(), descending, board.maxEntries(), board.minValue())
                .orTimeout(RANK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .join()
                .stream()
                .filter(row -> row.owner() != null && row.score() != null)
                .toList();

        Map<UUID, PlayerRepository.Identity> identities = profiles.identities(rows.stream()
                .map(Variable::owner)
                .toList());

        return rows.stream()
                .filter(row -> identities.containsKey(row.owner()))
                .map(row -> new Row(identities.get(row.owner()), row.score(), row.value()));
    }

    private static Throwable unwrap(Throwable failure) {
        return failure instanceof CompletionException && failure.getCause() != null
                ? failure.getCause()
                : failure;
    }

    // Types

    // 'value' is the stored text of a variable row, null for balances and playtime, which are formatted from 'score'
    public record Entry(int rank,
                        PlayerRepository.Identity holder,
                        double score,
                        @Nullable String value,
                        Source source) {}

    // 'computedAt' stays null until the first successful refresh
    public record Ranking(List<Entry> entries,
                          Map<UUID, Entry> byHolder,
                          @Nullable Instant computedAt) {

        public static final Ranking EMPTY = new Ranking(List.of(), Map.of(), null);

        private static Ranking of(List<Entry> entries) {
            Map<UUID, Entry> byHolder = HashMap.newHashMap(entries.size());

            for (Entry entry : entries) {
                byHolder.put(entry.holder().uuid(), entry);
            }

            return new Ranking(List.copyOf(entries), Collections.unmodifiableMap(byHolder), Instant.now());
        }

        public Optional<Entry> entryOf(UUID holder) {
            return Optional.ofNullable(byHolder.get(holder));
        }

        public PageResult<Entry> page(int page,
                                      int pageSize) {
            return PageResult.of(entries, page, pageSize);
        }

        public int size() {
            return entries.size();
        }

        public boolean loaded() {
            return computedAt != null;
        }
    }

    private record Row(PlayerRepository.Identity holder,
                       double score,
                       @Nullable String value) {}

    private static final class Board {

        private final Leaderboard definition;
        private final AtomicReference<CompletableFuture<Ranking>> running = new AtomicReference<>();
        private volatile Ranking ranking;
        private ScheduledTask task;

        private Board(Leaderboard definition,
                      Ranking ranking) {
            this.definition = definition;
            this.ranking = ranking;
        }

        // refresh-interval doesn't change what is ranked, so a ranking survives it
        private boolean ranksLike(Leaderboard other) {
            return definition.source().equals(other.source())
                    && definition.order() == other.order()
                    && definition.maxEntries() == other.maxEntries()
                    && definition.minValue() == other.minValue();
        }

        private void cancel() {
            if (task != null) {
                task.cancel();
                task = null;
            }
        }
    }
}