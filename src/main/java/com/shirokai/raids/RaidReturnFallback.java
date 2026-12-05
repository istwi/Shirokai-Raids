package com.shirokai.raids;

import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class RaidReturnFallback {
  private static final Logger LOG = LoggerFactory.getLogger("shirokai_raids");
  private static final List<Vec3> OFFSETS = offsets();

  private RaidReturnFallback() {}

  static List<RaidState.ReturnPosition> spawns(ServerPlayer player) {
    var targets = new ArrayList<RaidState.ReturnPosition>(3);
    var explicit = FabricLoader.getInstance().getConfigDir()
        .resolve("shirokai-raids/recovery-spawn.json");
    if (Files.exists(explicit)) {
      try {
        RaidState.ReturnPosition saved = JsonFiles.read(explicit, RaidState.ReturnPosition.class);
        if (saved != null) targets.add(saved);
      } catch (IOException | RuntimeException error) {
        LOG.debug("Não foi possível ler o spawn alternativo da raid", error);
      }
    }
    if (FabricLoader.getInstance().isModLoaded("shirokai_essentials")) {
      try {
        RaidState.ReturnPosition spawn = essentialsSpawn(player);
        if (spawn != null) targets.add(spawn);
      } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
        LOG.debug("Não foi possível consultar o spawn do Essentials", error);
      }
    }
    ServerLevel world = player.server.overworld();
    BlockPos pos = world.getSharedSpawnPos();
    targets.add(new RaidState.ReturnPosition(
        world.dimension().location().toString(), pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5,
        world.getSharedSpawnAngle(), 0.0f));
    return targets;
  }

  private static RaidState.ReturnPosition essentialsSpawn(ServerPlayer player)
      throws ReflectiveOperationException {
    Class<?> type = Class.forName("dev.shirokai.essentials.ShirokaiEssentials");
    Object essentials = type.getMethod("instance").invoke(null);
    if (essentials == null) return null;
    String key = (String) type.getMethod("spawnKey", ServerPlayer.class).invoke(essentials, player);
    Object data = type.getMethod("data").invoke(essentials);
    Object pos = data.getClass().getMethod("spawn", String.class).invoke(data, key);
    if (pos == null) return null;
    Class<?> position = pos.getClass();
    return new RaidState.ReturnPosition(
        (String) position.getMethod("dimension").invoke(pos),
        (Double) position.getMethod("x").invoke(pos),
        (Double) position.getMethod("y").invoke(pos),
        (Double) position.getMethod("z").invoke(pos),
        (Float) position.getMethod("yaw").invoke(pos),
        (Float) position.getMethod("pitch").invoke(pos));
  }

  static List<Vec3> nearby(Vec3 origin) {
    return OFFSETS.stream().map(origin::add).toList();
  }

  private static List<Vec3> offsets() {
    var offsets = new ArrayList<Vec3>();
    double[] heights = {0, 1, -1, 2, -2, 3, -3, 0.5, -0.5, 1.5, -1.5, 2.5, -2.5};
    for (int radius = 0; radius <= 4; ++radius) {
      for (double y : heights) {
        for (int x = -radius; x <= radius; ++x) {
          for (int z = -radius; z <= radius; ++z) {
            if (Math.max(Math.abs(x), Math.abs(z)) == radius && (radius != 0 || y != 0)) {
              offsets.add(new Vec3(x, y, z));
            }
          }
        }
      }
    }
    return List.copyOf(offsets);
  }
}
