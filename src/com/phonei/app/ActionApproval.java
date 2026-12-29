package com.phonei.app;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/** Repeat approval is limited to opening specific Android screens from a direct request. */
final class ActionApproval {
    static final Set<Command.Kind> SCOPES = Collections.unmodifiableSet(EnumSet.of(
        Command.Kind.WIFI, Command.Kind.BLUETOOTH, Command.Kind.SETTINGS, Command.Kind.DISPLAY,
        Command.Kind.SOUND, Command.Kind.BATTERY, Command.Kind.NOTIFICATIONS, Command.Kind.STORAGE,
        Command.Kind.DATE_TIME, Command.Kind.DATA_USAGE, Command.Kind.CALCULATOR
    ));

    static boolean canRemember(Command command, boolean direct, boolean routine) {
        return direct && !routine && SCOPES.contains(command.kind)
            && command.value == 0 && command.arg.isEmpty() && command.body.isEmpty();
    }

    static String preferenceKey(Command.Kind kind) {
        if (!SCOPES.contains(kind)) throw new IllegalArgumentException("Unsupported approval scope");
        return "actionApproval.v1." + kind.name();
    }

    private ActionApproval() {}
}
