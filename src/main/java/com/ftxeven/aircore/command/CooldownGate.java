package com.ftxeven.aircore.command;

import com.ftxeven.aircore.config.ConfigManager;
import com.ftxeven.aircore.core.command.CommandDispatcher;
import com.ftxeven.aircore.core.command.CommandHandler;
import com.ftxeven.aircore.core.command.CommandHandler.Invocation;
import com.ftxeven.aircore.service.ServiceManager;
import com.ftxeven.aircore.service.cooldown.CommandCooldownService;
import com.ftxeven.aircore.core.message.Messenger;
import com.ftxeven.aircore.core.message.Messenger.Message;
import com.ftxeven.aircore.util.TimeFormatter;
import org.bukkit.command.CommandSender;

import java.util.List;
import java.util.Map;
import java.util.Optional;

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
        Optional<CommandCooldownService.Active> active =
                services.commandCooldowns().active(commandKey, sender, args);

        active.ifPresent(running -> refuse(sender, running));
        return active.isEmpty();
    }

    private void refuse(CommandSender sender,
                        CommandCooldownService.Active running) {
        String timeout = TimeFormatter.duration(
                running.expiresAt(),
                configs.main().formatting(),
                configs.lang()
        );
        List<String> template = running.message() != null
                ? List.of(running.message())
                : configs.lang().get("errors.general.command-cooldown");

        messenger.send(sender, Message.of(template, Map.of("timeout", timeout)));
    }
}