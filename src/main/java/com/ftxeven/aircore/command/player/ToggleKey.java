package com.ftxeven.aircore.command.player;

import com.ftxeven.aircore.model.PlayerProfile.Toggles;
import com.ftxeven.aircore.permission.Permissions;

import java.util.function.BiFunction;
import java.util.function.Predicate;

public enum ToggleKey {

    MSG("msgtoggle", "chat.toggle.msg",
            Toggles::msg,
            (t, v) -> new Toggles(v, t.socialSpy(), t.chat(), t.mention(), t.announce(),
                    t.pay(), t.payConfirm(), t.tp(), t.tpAutoAccept(), t.tpConfirm())),

    SOCIAL_SPY("socialspy", "chat.spy.toggle",
            Toggles::socialSpy,
            (t, v) -> new Toggles(t.msg(), v, t.chat(), t.mention(), t.announce(),
                    t.pay(), t.payConfirm(), t.tp(), t.tpAutoAccept(), t.tpConfirm())),

    CHAT("chattoggle", "chat.toggle.chat",
            Toggles::chat,
            (t, v) -> new Toggles(t.msg(), t.socialSpy(), v, t.mention(), t.announce(),
                    t.pay(), t.payConfirm(), t.tp(), t.tpAutoAccept(), t.tpConfirm())),

    MENTIONS("mentiontoggle", "chat.toggle.mentions",
            Toggles::mention,
            (t, v) -> new Toggles(t.msg(), t.socialSpy(), t.chat(), v, t.announce(),
                    t.pay(), t.payConfirm(), t.tp(), t.tpAutoAccept(), t.tpConfirm())),

    ANNOUNCEMENTS("announcetoggle", "chat.toggle.announcements",
            Toggles::announce,
            (t, v) -> new Toggles(t.msg(), t.socialSpy(), t.chat(), t.mention(), v,
                    t.pay(), t.payConfirm(), t.tp(), t.tpAutoAccept(), t.tpConfirm())),

    PAY("paytoggle", "economy.pay.toggle.send",
            Toggles::pay,
            (t, v) -> new Toggles(t.msg(), t.socialSpy(), t.chat(), t.mention(), t.announce(),
                    v, t.payConfirm(), t.tp(), t.tpAutoAccept(), t.tpConfirm())),

    PAY_CONFIRM("payconfirmtoggle", "economy.pay.toggle.confirm",
            Toggles::payConfirm,
            (t, v) -> new Toggles(t.msg(), t.socialSpy(), t.chat(), t.mention(), t.announce(),
                    t.pay(), v, t.tp(), t.tpAutoAccept(), t.tpConfirm())),

    TP("tptoggle", "teleport.toggle.request",
            Toggles::tp,
            (t, v) -> new Toggles(t.msg(), t.socialSpy(), t.chat(), t.mention(), t.announce(),
                    t.pay(), t.payConfirm(), v, t.tpAutoAccept(), t.tpConfirm())),

    TP_AUTO_ACCEPT("tpautoaccept", "teleport.toggle.autoaccept",
            Toggles::tpAutoAccept,
            (t, v) -> new Toggles(t.msg(), t.socialSpy(), t.chat(), t.mention(), t.announce(),
                    t.pay(), t.payConfirm(), t.tp(), v, t.tpConfirm())),

    TP_CONFIRM("tpconfirmtoggle", "teleport.toggle.confirm",
            Toggles::tpConfirm,
            (t, v) -> new Toggles(t.msg(), t.socialSpy(), t.chat(), t.mention(), t.announce(),
                    t.pay(), t.payConfirm(), t.tp(), t.tpAutoAccept(), v));

    private final String commandKey;
    private final String langBase;
    private final String permission;
    private final String othersPermission;
    private final Predicate<Toggles> getter;
    private final BiFunction<Toggles, Boolean, Toggles> wither;

    ToggleKey(String commandKey,
              String langBase,
              Predicate<Toggles> getter,
              BiFunction<Toggles, Boolean, Toggles> wither) {
        this.commandKey = commandKey;
        this.langBase = langBase;
        this.permission = Permissions.Command.of(commandKey);
        this.othersPermission = Permissions.Command.others(commandKey);
        this.getter = getter;
        this.wither = wither;
    }

    public String commandKey() {
        return commandKey;
    }

    public String langBase() {
        return langBase;
    }

    public String permission() {
        return permission;
    }

    public String othersPermission() {
        return othersPermission;
    }

    public boolean get(Toggles toggles) {
        return getter.test(toggles);
    }

    public Toggles with(Toggles toggles,
                        boolean value) {
        return wither.apply(toggles, value);
    }
}