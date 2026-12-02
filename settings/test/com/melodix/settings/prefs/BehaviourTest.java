package com.melodix.settings.prefs;

public class BehaviourTest {
    static void check(boolean c, String m) { if (!c) { System.out.println("FAIL " + m); System.exit(1); } }
    public static void main(String[] a) {
        MemoryPrefStore disk = new MemoryPrefStore();
        Preferences p = new Preferences(disk);
        check(p.get(Behaviour.NAV_LABELS) && p.get(Behaviour.MINI_PROGRESS) && p.get(Behaviour.PANEL_BLUR), "defaults on");
        check(!p.get(Behaviour.MINI_COMPACT) && p.get(Behaviour.CORNERS).equals("standard"), "defaults off / standard");
        check(p.set(Behaviour.NAV_LABELS, "false") && !p.get(Behaviour.NAV_LABELS), "toggle saved");
        check(p.set(Behaviour.CORNERS, "round") && p.get(Behaviour.CORNERS).equals("round"), "choice saved");
        check(!p.set(Behaviour.CORNERS, "huge") && p.get(Behaviour.CORNERS).equals("round"), "unknown choice refused");
        check(!p.set(Behaviour.MINI_COMPACT, "maybe"), "non-boolean refused");
        Preferences after = new Preferences(disk);   // relaunch over the same store
        check(!after.get(Behaviour.NAV_LABELS) && after.get(Behaviour.CORNERS).equals("round"), "survives a restart");
        after.reset(Behaviour.NAV_LABELS);
        check(after.get(Behaviour.NAV_LABELS), "reset restores default");
        check(after.get(Behaviour.LIB_SORT).equals("default") && after.get(Behaviour.LIB_PIN_LIKED), "library defaults");
        check(after.set(Behaviour.LIB_SORT, "az") && new Preferences(disk).get(Behaviour.LIB_SORT).equals("az"), "library sort survives a restart");
        check(!after.set(Behaviour.LIB_SORT, "random"), "unknown sort refused");
        System.out.println("behaviour tests: all passed");
    }
}
