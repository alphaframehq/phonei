package com.phonei.app;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/** Explicit fixed Phone tiles only. Parameterized, web, message and routine commands never enter this path. */
final class PhoneShortcutPolicy {
    private static final Set<Command.Kind> KINDS=Collections.unmodifiableSet(EnumSet.of(
        Command.Kind.WIFI,Command.Kind.BLUETOOTH,Command.Kind.SETTINGS,Command.Kind.DISPLAY,
        Command.Kind.SOUND,Command.Kind.BATTERY,Command.Kind.NOTIFICATIONS,Command.Kind.STORAGE,
        Command.Kind.DATE_TIME,Command.Kind.DATA_USAGE,Command.Kind.CALCULATOR,Command.Kind.CAMERA));
    static Command command(Command.Kind kind){
        return kind!=null&&KINDS.contains(kind)?new Command(kind,0):null;
    }
    static boolean ready(boolean foreground,boolean unlocked,boolean currentPhone,
                         boolean noRoutine,boolean noTeaching,boolean noSharedDraft,boolean noBusy){
        return foreground&&unlocked&&currentPhone&&noRoutine&&noTeaching&&noSharedDraft&&noBusy;
    }
    private PhoneShortcutPolicy(){}
}
