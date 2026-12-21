package guardtest;

import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;

public final class Launch {
    public static void main(String[] args) throws Exception {
        ClassLoader loader = new Knot(EnvType.CLIENT).init(new String[]{"--gameDir", "."});
        loader.loadClass("de.xxfab.invalidmoveguard.Checks").getMethod("run", boolean.class).invoke(null, args.length > 0);
    }
}
