package de.xxfab.invalidmoveguard;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;

public final class InvalidMoveGuardClient implements ClientModInitializer {
    private static final Logger LOG = LoggerFactory.getLogger("InvalidMoveGuard");
    private static volatile boolean poseAhead;

    @Override
    public void onInitializeClient() {
        LOG.info("Movement guard loaded for Minecraft 1.21.11");
        if (!FabricLoader.getInstance().isModLoaded("easyplacefixplus")) return;
        ClientPlayConnectionEvents.JOIN.register((listener, sender, client) -> {
            var server = listener.getServerData();
            selectServer(server == null ? null : server.ip);
        });
        ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> selectServer(null));
    }

    public static boolean poseAhead() {
        return poseAhead;
    }

    static void selectServer(String address) {
        PistonGuard.discardAttempt();
        poseAhead = address != null && usePoseAhead(address);
        if (poseAhead) LOG.info("EasyPlaceFixPlus 'Aim one tick ahead' selected for this session");
    }

    private static boolean usePoseAhead(String address) {
        var config = FabricLoader.getInstance().getConfigDir().resolve("invalidmoveguard-pose-ahead.txt");
        if (!Files.isRegularFile(config)) return false;
        var target = ServerAddress.parseString(address);
        try (var lines = Files.lines(config)) {
            return lines.map(String::strip).filter(s -> !s.isEmpty() && !s.startsWith("#"))
                    .filter(ServerAddress::isValidAddress).map(ServerAddress::parseString)
                    .anyMatch(s -> s.getHost().equalsIgnoreCase(target.getHost()) && s.getPort() == target.getPort());
        } catch (IOException | UncheckedIOException e) {
            LOG.warn("Cannot read EasyPlaceFixPlus server list", e);
            return false;
        }
    }
}
