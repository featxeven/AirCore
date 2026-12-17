package com.ftxeven.aircore.module.chat.input;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.module.chat.ChatConfig;
import com.ftxeven.aircore.module.chat.PlayerTextRenderer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerEditBookEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.permissions.Permissible;

import java.util.ArrayList;
import java.util.List;

public final class PlayerInputFormatter {

    private final ConfigManager configs;

    public PlayerInputFormatter(ConfigManager configs) {
        this.configs = configs;
    }

    public void handleSignChange(SignChangeEvent event) {
        if (!enabled(input().signs())) {
            return;
        }

        Player player = event.getPlayer();
        int lines = event.lines().size();

        for (int i = 0; i < lines; i++) {
            Component line = event.line(i);

            if (line != null && !PlainTextComponentSerializer.plainText().serialize(line).isEmpty()) {
                event.line(i, render(line, player));
            }
        }
    }

    public void handleAnvilRename(PrepareAnvilEvent event) {
        if (!enabled(input().anvil())) {
            return;
        }

        AnvilView view = event.getView();
        String raw = view.getRenameText();

        if (raw == null || raw.isEmpty()) {
            return;
        }

        if (!(view.getPlayer() instanceof Player player)) {
            return;
        }

        ItemStack result = event.getResult();

        if (result == null) {
            return;
        }

        ItemMeta meta = result.getItemMeta();

        if (meta == null) {
            return;
        }

        // The result's name is the rename text as the server and other plugins left it
        Component renamed = meta.displayName() != null
                ? meta.displayName()
                : Component.text(raw);

        meta.displayName(render(renamed, player));

        result.setItemMeta(meta);
        event.setResult(result);
    }

    public void handleBookEdit(PlayerEditBookEvent event) {
        if (!event.isSigning() || !enabled(input().books())) {
            return;
        }

        Player player = event.getPlayer();
        BookMeta meta = event.getNewBookMeta();
        List<Component> pages = meta.pages();

        for (int i = 0; i < pages.size(); i++) {
            meta.page(i + 1, render(pages.get(i), player));
        }

        event.setNewBookMeta(meta);
    }

    private boolean enabled(ChatConfig.InputToggle toggle) {
        return configs.chat().enabled() && toggle.enabled();
    }

    private ChatConfig.PlayerInput input() {
        return configs.chat().playerInput();
    }

    private Component render(Component original,
                             Permissible sender) {
        List<Component> foreign = new ArrayList<>();
        String raw = PlayerTextRenderer.detach(original, foreign);

        Component rendered = PlayerTextRenderer.render(
                raw,
                configs.main().formatting().messageFormat(),
                sender);

        return PlayerTextRenderer.attach(rendered, foreign);
    }
}