package dev.hexie.renderer.sable;

import dev.hexie.renderer.neoforge.VanillaForwardPrograms;

public final class ShipPrograms {
    /** Delegates to unified {@link VanillaForwardPrograms} (uses real lightmap UV2 + {@code hexieRotation} + {@code hexieShadeSurface}). */
    public static String patch(String source, String name, boolean vertex) {
        return VanillaForwardPrograms.patch(source, name, vertex);
    }
}
