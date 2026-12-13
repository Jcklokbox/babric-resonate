package resonate.build;

import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;

/** Remap the official dev input using Knot without initializing Minecraft or AWT. */
public final class Bootstrap implements PreLaunchEntrypoint {
    @Override public void onPreLaunch() {
        System.out.println("RESONATE_REMAP_READY");
        System.exit(0);
    }
}
