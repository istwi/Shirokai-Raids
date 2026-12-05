package com.shirokai.raids;

import java.lang.reflect.Method;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.LoggerFactory;

final class GuardRaidAccess {
  GuardRaidAccess() {}

  private static boolean present() {
    return FabricLoader.getInstance().isModLoaded("shirokai_guard");
  }

  static boolean teleport(
      ServerPlayer player,
      ServerLevel world,
      double x,
      double y,
      double z,
      float yaw,
      float pitch,
      String raid) {
    if (!GuardRaidAccess.present()) {
      return player.teleportTo(world, x, y, z, Set.of(), yaw, pitch);
    }
    try {
      return (Boolean)
          Class.forName("dev.shirokai.guard.api.GuardEntryApi")
              .getMethod(
                  "teleportRaid",
                  UUID.class,
                  String.class,
                  Double.TYPE,
                  Double.TYPE,
                  Double.TYPE,
                  Float.TYPE,
                  Float.TYPE,
                  String.class)
              .invoke(
                  null,
                  player.getUUID(),
                  world.dimension().location().toString(),
                  x,
                  y,
                  z,
                  Float.valueOf(yaw),
                  Float.valueOf(pitch),
                  raid);
    } catch (ReflectiveOperationException e) {
      LoggerFactory.getLogger("shirokai_raids")
          .error("Guard instalado sem API de entrada compatível; teleporte recusado", e);
      return false;
    }
  }

  static boolean canReturn(ServerPlayer player, ServerLevel world, double x, double y, double z) {
    if (!GuardRaidAccess.present()) {
      return true;
    }
    try {
      Class<?> api = Class.forName("dev.shirokai.guard.api.GuardEntryApi");
      Class<?>[] signature = {UUID.class, String.class, double.class, double.class, double.class};
      Method check;
      try {
        check = api.getMethod("canReturnFromRaid", signature);
      } catch (NoSuchMethodException olderGuard) {
        check = api.getMethod("canTeleport", signature);
      }
      return (Boolean) check.invoke(
          null, player.getUUID(), world.dimension().location().toString(), x, y, z);
    } catch (LinkageError | ReflectiveOperationException error) {
      return false;
    }
  }

  static void invalidate(UUID player) {
    GuardRaidAccess.call("invalidatePlayer", UUID.class, player);
  }

  static void end(String raid) {
    GuardRaidAccess.call("endRaid", String.class, raid);
  }

  private static void call(String method, Class<?> type, Object value) {
    if (!GuardRaidAccess.present()) {
      return;
    }
    try {
      Class.forName("dev.shirokai.guard.api.GuardEntryApi")
          .getMethod(method, type)
          .invoke(null, value);
    } catch (ReflectiveOperationException e) {
      LoggerFactory.getLogger("shirokai_raids").error("Falha na invalidação Guard", e);
    }
  }
}
