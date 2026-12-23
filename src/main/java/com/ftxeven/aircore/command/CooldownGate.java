package com.ftxeven.aircore.command;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.command.CommandDispatcher;
import com.ftxeven.aircore.core.command.CommandHandler;
import com.ftxeven.aircore.core.command.CommandHandler.Invocation;
import com.ftxeven.aircore.service.CommandCooldownService;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.util.Messenger;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.command.CommandSender;

import java.util.List;
import java.util.Map;

public final class CooldownGate implements CommandDispatcher.Gate {

    private final ConfigManager configs;
    private final Messenger messenger;
    private final ServiceManager services;

    public CooldownGate(ConfigManager configs,
                        Messenger messenger,
                        ServiceManager services) {
        this.configs = configs;
        this.messenger = messenger;
        this.services = services;
    }

    @Override
    public boolean allows(CommandHandler handler,
                          Invocation invocation) {
        return check(handler.id(), invocation.sender(), invocation.args());
    }

    // false, after telling the sender, while the cooldown of 'commandKey' (commands.yml > cooldowns) is still running
    public boolean check(String commandKey,
                         CommandSender sender,
                         String[] args) {
        CommandCooldownService.Verdict verdict = services.commandCooldowns().check(commandKey, sender, args);

        if (!(verdict instanceof CommandCooldownService.Verdict.Blocked blocked)) {
            return true;
        }

        String timeout = TimeFormatter.duration(
                blocked.expiresAt(),
                configs.main().formatting(),
                configs.lang()
        );
        List<String> template = blocked.customMessage() != null
                ? List.of(blocked.customMessage())
                : configs.lang().get("errors.general.command-cooldown");

        messenger.send(sender, template, Map.of("timeout", timeout));
        return false;
    }
}