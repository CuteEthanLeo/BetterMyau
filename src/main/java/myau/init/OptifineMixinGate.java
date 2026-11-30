package myau.init;

/**
 * Whether OptiFine is in this game. Mixins named {@code *OptifineVia} hook methods that only
 * OptiFine has; Mixin 0.7 fails a mixin whose target method is missing, so those are applied only
 * when this says yes (in the mod edition by {@link MyauMixinPlugin}, in the inject edition by
 * {@code myau.inject.InjectMixinPlugin}).
 */
public final class OptifineMixinGate {
    private OptifineMixinGate() { }

    private static Boolean present;

    public static synchronized boolean present() {
        if (present == null) present = find("net/optifine/reflect/ReflectorForge.class") || find("optifine/OptiFineForgeTweaker.class");
        return present;
    }

    /** True for a mixin that may be applied in this game. */
    public static boolean applies(String mixinClassName) {
        return mixinClassName == null || !mixinClassName.endsWith("OptifineVia") || present();
    }

    private static boolean find(String resource) {
        try {
            // The game's own class loader sees the mods; the one that loaded this class may not.
            ClassLoader game = net.minecraft.launchwrapper.Launch.classLoader;
            if (game != null && game.getResource(resource) != null) return true;
        } catch (Throwable ignored) {
            // No launch wrapper (the offline checks): fall through.
        }
        ClassLoader own = OptifineMixinGate.class.getClassLoader();
        return own != null && own.getResource(resource) != null;
    }
}
