package com.shirokai.raids;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class RaidReturnFallback {
  static final Set<String> DESTINATION_FAILURES =
      Set.of(
          "dimensão de origem indisponível",
          "destino salvo inválido",
          "destino salvo sem piso seguro ou obstruído",
          "entrada ou teleporte de retorno recusado pelo Guard",
          "teleporte recusado ou destino não confirmado");
  private static final Set<UUID> ACTIVE = new HashSet<UUID>();
  private static final Map<UUID, RaidState.ReturnPosition> OVERRIDES =
      new HashMap<UUID, RaidState.ReturnPosition>();
  private static final Logger LOG = LoggerFactory.getLogger("shirokai_raids");

  public static RaidState.ReturnPosition overrideOrigin(
      RaidState.ReturnPosition original, ServerPlayer player) {
    return OVERRIDES.getOrDefault(player.getUUID(), original);
  }

  private RaidReturnFallback() {}

  static Object field(Object owner, String name) throws ReflectiveOperationException {
    Field f = owner.getClass().getDeclaredField(name);
    f.setAccessible(true);
    return f.get(owner);
  }

  static void field(Object owner, String name, Object value) throws ReflectiveOperationException {
    Field f = owner.getClass().getDeclaredField(name);
    f.setAccessible(true);
    f.set(owner, value);
  }

  static Object invoke(Object owner, String name, Class<?>[] types, Object... args)
      throws ReflectiveOperationException {
    Method m = owner.getClass().getDeclaredMethod(name, types);
    m.setAccessible(true);
    try {
      return m.invoke(owner, args);
    } catch (InvocationTargetException e) {
      Throwable throwable = e.getCause();
      if (throwable instanceof RuntimeException) {
        RuntimeException runtime = (RuntimeException) throwable;
        throw runtime;
      }
      throw e;
    }
  }

  static RaidState.ReturnPosition target(ServerPlayer p)
      throws ReflectiveOperationException, IOException {
    Path explicit =
        FabricLoader.getInstance().getConfigDir().resolve("shirokai-raids/recovery-spawn.json");
    if (Files.exists(explicit, new LinkOption[0])) {
      return JsonFiles.read(explicit, RaidState.ReturnPosition.class);
    }
    if (FabricLoader.getInstance().isModLoaded("shirokai_essentials")) {
      Class<?> type = Class.forName("dev.shirokai.essentials.ShirokaiEssentials");
      Object app = type.getMethod("instance", new Class[0]).invoke(null, new Object[0]);
      if (app == null) {
        throw new IllegalStateException("Essentials ainda não está pronto");
      }
      Object key = type.getMethod("spawnKey", ServerPlayer.class).invoke(app, p);
      Object data = type.getMethod("data", new Class[0]).invoke(app, new Object[0]);
      Object pos = data.getClass().getMethod("spawn", String.class).invoke(data, key);
      if (pos != null) {
        Class<?> c = pos.getClass();
        return new RaidState.ReturnPosition(
            (String) c.getMethod("dimension", new Class[0]).invoke(pos, new Object[0]),
            (Double) c.getMethod("x", new Class[0]).invoke(pos, new Object[0]),
            (Double) c.getMethod("y", new Class[0]).invoke(pos, new Object[0]),
            (Double) c.getMethod("z", new Class[0]).invoke(pos, new Object[0]),
            ((Float) c.getMethod("yaw", new Class[0]).invoke(pos, new Object[0])).floatValue(),
            ((Float) c.getMethod("pitch", new Class[0]).invoke(pos, new Object[0])).floatValue());
      }
      LOG.warn("Spawn Essentials não configurado para {}; tentando spawn global do mundo", key);
    }
    ServerLevel world = p.server.overworld();
    BlockPos pos = world.getSharedSpawnPos();
    return new RaidState.ReturnPosition(
        world.dimension().location().toString(),
        (double) pos.getX() + 0.5,
        pos.getY(),
        (double) pos.getZ() + 0.5,
        world.getSharedSpawnAngle(),
        0.0f);
  }

  static boolean safe(Object mod, ServerPlayer p, ServerLevel world, Vec3 point)
      throws ReflectiveOperationException {
    BlockPos block = BlockPos.containing(point);
    if (point.y <= (double) world.getMinBuildHeight()
        || point.y + (double) p.getBbHeight() >= (double) world.getMaxBuildHeight()
        || !world.getWorldBorder().isWithinBounds(block)) {
      return false;
    }
    world.getChunkAt(block);
    return (Boolean)
        RaidReturnFallback.invoke(
            mod,
            "safeBodyAt",
            new Class[] {
              ServerLevel.class, ServerPlayer.class, Vec3.class, Entity.class, Boolean.TYPE
            },
            world,
            p,
            point,
            null,
            true);
  }

  /*
   * WARNING - Removed try catching itself - possible behaviour change.
   */
  public static boolean trySpawn(Object mod, ServerPlayer p, String reason) {
    if (!DESTINATION_FAILURES.contains(reason) || !ACTIVE.add(p.getUUID())) {
      return false;
    }
    RaidState state = null;
    RaidState.ReturnPosition original = null;
    boolean recovered = false;
    try {
      state = (RaidState) RaidReturnFallback.field(mod, "state");
      original = state.returns.get(p.getUUID().toString());
      if (original == null) {
        boolean bl = false;
        return bl;
      }
      RaidState.ReturnPosition spawn = RaidReturnFallback.target(p);
      spawn.raid = original.raid;
      if (spawn.dimension == null
          || !Double.isFinite(spawn.x + spawn.y + spawn.z)
          || Math.abs(spawn.x) > 2.9999984E7
          || Math.abs(spawn.z) > 2.9999984E7
          || !Float.isFinite(spawn.yaw + spawn.pitch)) {
        throw new IllegalArgumentException("Spawn alternativo inválido");
      }
      ResourceLocation id = ResourceLocation.tryParse(spawn.dimension);
      if (id == null) {
        throw new IllegalArgumentException("Dimensão do spawn inválida");
      }
      ServerLevel world = p.server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
      if (world == null) {
        throw new IllegalArgumentException("Dimensão do spawn indisponível");
      }
      Object attempt = ((Map) RaidReturnFallback.field(mod, "returnAttempts")).get(p.getUUID());
      if (attempt == null) {
        boolean bl = false;
        return bl;
      }
      block8:
      for (int radius = 0; radius <= 4; ++radius) {
        for (int dy : new int[] {0, 1, -1, 2, -2, 3, -3}) {
          for (int dx = -radius; dx <= radius; ++dx) {
            for (int dz = -radius; dz <= radius; ++dz) {
              Vec3 point;
              if (radius > 0 && Math.max(Math.abs(dx), Math.abs(dz)) != radius
                  || !RaidReturnFallback.safe(
                      mod,
                      p,
                      world,
                      point =
                          new Vec3(
                              spawn.x + (double) dx, spawn.y + (double) dy, spawn.z + (double) dz)))
                continue;
              RaidState.ReturnPosition candidate =
                  new RaidState.ReturnPosition(
                      spawn.dimension, point.x, point.y, point.z, spawn.yaw, spawn.pitch);
              candidate.raid = original.raid;
              OVERRIDES.put(p.getUUID(), candidate);
              RaidReturnFallback.field(attempt, "next", 0L);
              recovered =
                  (Boolean)
                      RaidReturnFallback.invoke(
                          mod, "attemptReturn", new Class[] {ServerPlayer.class}, p);
              if (!recovered) break block8;
              LOG.info(
                  "Retorno alternativo da raid confirmado no spawn para {}: {} [{}, {}, {}]",
                  p.getUUID(),
                  spawn.dimension,
                  point.x,
                  point.y,
                  point.z);
              p.sendSystemMessage(
                  RaidMessages.chat(
                      "O local anterior estava indisponível. Você foi levado ao spawn com"
                          + " segurança."));
              boolean bl = true;
              return bl;
            }
          }
        }
      }
      LOG.warn(
          "Spawn alternativo não confirmado para {}; origem e bloqueio de recuperação preservados",
          (Object) p.getUUID());
      boolean bl = false;
      return bl;
    } catch (Exception failure) {
      LOG.warn(
          "Falha ao tentar spawn alternativo para {}; origem preservada",
          (Object) p.getUUID(),
          (Object) failure);
      boolean bl = false;
      return bl;
    } finally {
      if (!recovered && state != null && original != null) {
        state.returns.put(p.getUUID().toString(), original);
      }
      OVERRIDES.remove(p.getUUID());
      ACTIVE.remove(p.getUUID());
    }
  }

  public static String pendingMessage(Object mod, ServerPlayer p) {
    try {
      Object attempt = ((Map) RaidReturnFallback.field(mod, "returnAttempts")).get(p.getUUID());
      String reason =
          attempt == null
              ? "aguardando próxima tentativa"
              : String.valueOf(RaidReturnFallback.field(attempt, "reason"));
      return "Retorno pendente: "
          + (reason.isBlank() ? "aguardando próxima tentativa" : reason)
          + ". "
          + (DESTINATION_FAILURES.contains(reason)
              ? "O spawn alternativo também não pôde ser confirmado. Avise um administrador e"
                    + " confira o console."
              : "Tente sair da raid pelo menu /raid novamente após corrigir essa condição.");
    } catch (Exception e) {
      LOG.warn("Motivo do retorno indisponível", e);
      return "Retorno pendente. Tente sair da raid pelo menu /raid novamente e confira o console.";
    }
  }
}
