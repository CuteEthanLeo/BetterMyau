package myau.inject;

import myau.init.MyauMixinPlugin;

import java.util.List;

/**
 * The mixin plugin of the inject edition's own configuration. That configuration lists its mixins
 * itself, so nothing is scanned here; what it takes from the mod edition's plugin is the decision
 * which mixins fit this game (the OptiFine-only ones are left out without OptiFine).
 */
public final class InjectMixinPlugin extends MyauMixinPlugin {
    @Override
    public List<String> getMixins() {
        return null;
    }
}
