package com.shirokai.raids;

import java.util.Comparator;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

final class RaidChunkLease implements AutoCloseable {
  private static final TicketType<UUID> TYPE =
      TicketType.create("shirokai_raids", Comparator.comparing(UUID::toString));
  private final ServerLevel world;
  private final ChunkPos center;
  private final UUID owner = UUID.randomUUID();
  private final int radius;
  private boolean closed;

  RaidChunkLease(ServerLevel world, ChunkPos center, double arenaRadius) {
    this.world = world;
    this.center = center;
    this.radius = RaidChunkLease.radiusFor(arenaRadius);
    world.getChunkSource().addRegionTicket(TYPE, center, this.radius, this.owner);
  }

  static int radiusFor(double radius) {
    if (!Double.isFinite(radius) || radius < 8.0 || radius > 128.0) {
      throw new IllegalArgumentException("Raio da arena inválido");
    }
    return (int) Math.ceil(radius / 16.0) + 1;
  }

  int radius() {
    return this.radius;
  }

  boolean closed() {
    return this.closed;
  }

  @Override
  public void close() {
    if (this.closed) {
      return;
    }
    this.world.getChunkSource().removeRegionTicket(TYPE, this.center, this.radius, this.owner);
    this.closed = true;
  }
}
