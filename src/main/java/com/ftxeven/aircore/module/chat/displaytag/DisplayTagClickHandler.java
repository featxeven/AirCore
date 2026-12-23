package com.ftxeven.aircore.module.chat.displaytag;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.gui.GuiSession;
import com.ftxeven.aircore.core.gui.OpenOptions;
import com.ftxeven.aircore.gui.PluginGuiManager;
import com.ftxeven.aircore.gui.SessionKeys;
import com.ftxeven.aircore.gui.action.GuiActions;
import com.ftxeven.aircore.module.chat.ChatConfig;
import com.ftxeven.aircore.module.chat.displaytag.DisplayTagClickRegistry.ClickResolution;
import com.ftxeven.aircore.util.Messenger;
import io.papermc.paper.connection.PlayerGameConnection;
import io.papermc.paper.event.player.PlayerCustomClickEvent;
import net.kyori.adventure.key.Key;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class DisplayTagClickHandler {

    private static final String NAMESPACE = "aircore";
    private static final String KEY_PREFIX = "display-tag/";

    private final DisplayTagClickRegistry clicks;
    private final ConfigManager configs;
    private final Messenger messenger;
    private final PluginGuiManager guiManager;

    public DisplayTagClickHandler(DisplayTagClickRegistry clicks,
                                  ConfigManager configs,
                                  Messenger messenger,
                                  PluginGuiManager guiManager) {
        this.clicks = clicks;
        this.configs = configs;
        this.messenger = messenger;
        this.guiManager = guiManager;
    }

    public void handle(PlayerCustomClickEvent event) {
        Key id = event.getIdentifier();

        if (!id.namespace().equals(NAMESPACE) || !id.value().startsWith(KEY_PREFIX)) {
            return;
        }

        if (!(event.getCommonConnection() instanceof PlayerGameConnection connection)) {
            return;
        }

        Player viewer = connection.getPlayer();
        String token = id.value().substring(KEY_PREFIX.length());

        switch (clicks.resolve(token)) {
            case ClickResolution.NotFound ignored -> {
                // unknown/spoofed token
            }
            case ClickResolution.Expired(String tagKey) ->
                    sendExpiredMessage(viewer, tagKey);
            case ClickResolution.Valid(String tagKey, UUID ownerUuid, DisplayTagClickContext context) ->
                    openPreview(viewer, tagKey, ownerUuid, context);
        }
    }

    private void openPreview(Player viewer,
                             String tagKey,
                             UUID ownerUuid,
                             DisplayTagClickContext context) {
        ChatConfig.DisplayTag tag = configs.chat().displayTags().get(tagKey);

        if (tag == null
                || !tag.hasGui()
                || !GuiActions.enabled(guiManager.guis(), tag.gui())) {
            return;
        }

        Map<String, Object> attributes = previewAttributes(context);
        attributes.put(GuiSession.ATTR_TARGET, ownerUuid);

        guiManager.guis().open(viewer, tag.gui(), Map.of(), OpenOptions.entry(attributes, List.of()));
    }

    private static Map<String, Object> previewAttributes(DisplayTagClickContext context) {
        Map<String, Object> attributes = new HashMap<>();

        switch (context) {
            case DisplayTagClickContext.ItemPreview preview ->
                    attributes.put(SessionKeys.PREVIEW_ITEM, preview.item());

            case DisplayTagClickContext.InventoryPreview preview -> {
                attributes.put(SessionKeys.PREVIEW_CONTENTS, preview.contents());
                attributes.put(SessionKeys.PREVIEW_ARMOR, preview.armor());

                if (preview.offhand() != null) {
                    attributes.put(SessionKeys.PREVIEW_OFFHAND, preview.offhand());
                }
            }

            case DisplayTagClickContext.EnderChestPreview preview ->
                    attributes.put(SessionKeys.PREVIEW_CONTENTS, preview.contents());

            case DisplayTagClickContext.ShulkerPreview preview -> {
                attributes.put(SessionKeys.PREVIEW_ITEM, preview.shulkerItem());
                attributes.put(SessionKeys.PREVIEW_CONTENTS, preview.contents());
            }
        }

        return attributes;
    }

    private void sendExpiredMessage(Player viewer,
                                    String tagKey) {
        messenger.send(viewer, configs.lang().get("chat.display-tags." + tagKey + ".expired"));
    }
}