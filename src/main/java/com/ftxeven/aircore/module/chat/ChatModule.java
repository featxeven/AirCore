package com.ftxeven.aircore.module.chat;

import com.ftxeven.aircore.module.ModuleContext;
import com.ftxeven.aircore.module.PluginModule;
import com.ftxeven.aircore.module.afk.AfkModule;
import com.ftxeven.aircore.service.text.PlayerText;
import com.ftxeven.aircore.core.message.MiniText;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.permissions.Permissible;

import java.util.List;

// chat: what players say to everyone and to each other, and what they type elsewhere
public final class ChatModule implements PluginModule, Listener {

    private final ModuleContext context;
    private final ChatConfig config;
    private final ChatMessages messages;
    private final ChatGuard guard;
    private final Channels channels;
    private final ChatFormat format;
    private final ChatDecorations decorations;
    private final PublicChat publicChat;
    private final DirectMessages direct;
    private final Nicknames nicknames;
    private final Listener chatListener = new Listener() {}; // apart, for its configured priority

    public ChatModule(ModuleContext context,
                      AfkModule afk) {
        this.context = context;
        this.config = context.configs().chat();
        this.messages = new ChatMessages(context);
        this.guard = new ChatGuard(context);
        this.channels = new Channels(context, messages);
        this.format = new ChatFormat(context);
        this.decorations = new ChatDecorations(context, messages);
        this.publicChat = new PublicChat(context, guard, channels, format, new Mentions(context, afk), decorations);
        this.direct = new DirectMessages(context, guard, decorations, messages, afk);
        this.nicknames = new Nicknames(context, messages);
    }

    public ChatMessages messages() {
        return messages;
    }

    public Channels channels() {
        return channels;
    }

    public DirectMessages direct() {
        return direct;
    }

    public Nicknames nicknames() {
        return nicknames;
    }

    // as if 'player' had typed it
    public void say(Player player,
                    Component message) {
        publicChat.accept(player, message);
    }

    // Lifecycle

    @Override
    public boolean enabled() {
        return config.enabled();
    }

    @Override
    public void start() {
        config.actions().forEach(actions -> context.actions().check(actions, problem ->
                context.logger().warning(config.fileName() + ": " + problem)));

        Bukkit.getPluginManager().registerEvent(
                AsyncChatEvent.class,
                chatListener,
                config.general().eventPriority(),
                (listener, event) -> {
                    if (event instanceof AsyncChatEvent chat && enabled()) {
                        chat.setCancelled(true);
                        publicChat.accept(chat.getPlayer(), chat.message());
                    }
                },
                context.plugin(),
                true);
    }

    @Override
    public void reload() {
        stop();
        format.reset();
        start();
    }

    @Override
    public void stop() {
        HandlerList.unregisterAll(chatListener);
    }

    @Override
    public void quit(Player player) {
        guard.quit(player.getUniqueId());
        channels.quit(player.getUniqueId());
        direct.quit(player.getUniqueId());
    }

    // Events

    @EventHandler
    public void onClick(PlayerCustomClickEvent event) {
        decorations.click(event);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSign(SignChangeEvent event) {
        if (!formats(config.playerInput().signs())) {
            return;
        }

        for (int i = 0; i < event.lines().size(); i++) {
            Component line = event.line(i);

            if (line != null && !MiniText.plain(line).isEmpty()) {
                event.line(i, typed(line, event.getPlayer()));
            }
        }
    }

    @EventHandler
    public void onAnvil(PrepareAnvilEvent event) {
        AnvilView view = event.getView();
        String text = view.getRenameText();
        ItemStack result = event.getResult();

        if (!formats(config.playerInput().anvil())
                || text == null || text.isEmpty()
                || result == null
                || !(view.getPlayer() instanceof Player player)) {
            return;
        }

        ItemMeta meta = result.getItemMeta();

        if (meta == null) {
            return;
        }

        // the result's name is the rename text as the server and other plugins left it
        Component renamed = meta.displayName() != null ? meta.displayName() : Component.text(text);

        meta.displayName(typed(renamed, player));
        result.setItemMeta(meta);
        event.setResult(result);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBook(PlayerEditBookEvent event) {
        if (!event.isSigning() || !formats(config.playerInput().books())) {
            return;
        }

        BookMeta meta = event.getNewBookMeta();
        List<Component> pages = meta.pages();

        for (int i = 0; i < pages.size(); i++) {
            meta.page(i + 1, typed(pages.get(i), event.getPlayer()));
        }

        event.setNewBookMeta(meta);
    }

    // Internals

    private boolean formats(boolean input) {
        return enabled() && input;
    }

    private Component typed(Component original,
                            Permissible sender) {
        return PlayerText.render(original, context.configs().main().formatting().messageFormat(), sender);
    }
}