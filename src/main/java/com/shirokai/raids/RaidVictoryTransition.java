package com.shirokai.raids;

import com.cobblemon.mod.common.entity.pokemon.PokemonEntity;
import java.util.Collection;
import java.util.UUID;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

final class RaidVictoryTransition implements AutoCloseable {
  static final int BURST_TICK = 30;
  static final int REVEAL_TICK = 60;
  private final PokemonEntity boss;
  private final RaidChunkLease chunks;
  private final ServerBossEvent bar;
  private final ServerLevel world;
  private final Vec3 origin;
  private final float scale;
  private final double centerY;
  private int age;
  private boolean closed;

  RaidVictoryTransition(PokemonEntity boss, RaidChunkLease chunks, ServerBossEvent bar) {
    this.boss = boss;
    this.chunks = chunks;
    this.bar = bar;
    this.world = (ServerLevel) boss.level();
    this.origin = boss.position();
    this.scale = boss.getPokemon().getScaleModifier();
    this.centerY = this.origin.y + (double) Math.min(3.0f, boss.getBbHeight() / 2.0f);
  }

  void begin(String name, Collection<ServerPlayer> viewers) {
    this.boss.getEntityData().set(PokemonEntity.getUNBATTLEABLE(), true);
    this.boss.setNoGravity(true);
    this.boss.setDeltaMovement(Vec3.ZERO);
    this.bar.removeAllPlayers();
    viewers.forEach(this.bar::addPlayer);
    this.bar.setName(RaidMessages.component(RaidMessages.msg("bossbar.vitoria", new Object[0])));
    this.bar.setColor(BossEvent.BossBarColor.WHITE);
    this.bar.setProgress(1.0f);
    RaidPresentation.victory(this.boss, name, viewers);
  }

  boolean known(Entity entity) {
    return !this.closed && entity == this.boss;
  }

  boolean known(UUID entity) {
    return !this.closed && this.boss.getUUID().equals(entity);
  }

  boolean pokemon(UUID id) {
    return !this.closed && this.boss.getPokemon().getUuid().equals(id);
  }

  void removeViewer(ServerPlayer player) {
    this.bar.removePlayer(player);
  }

  int age() {
    return this.age;
  }

  static float scaleAt(float original, int tick) {
    return original
        * (float) (1.0 - 0.55 * Math.pow(Math.clamp((double) tick / 30.0, 0.0, 1.0), 2.0));
  }

  boolean tick() {
    if (this.closed) {
      return true;
    }
    ++this.age;
    this.bar.setProgress(1.0f - Math.min(1.0f, (float) this.age / 60.0f));
    if (this.age < 30 && !this.boss.isRemoved()) {
      if (this.age % 2 == 0) {
        this.boss
            .getPokemon()
            .setScaleModifier(RaidVictoryTransition.scaleAt(this.scale, this.age));
        this.boss.setPos(
            this.origin.x, this.origin.y + 0.3 * (double) this.age / 30.0, this.origin.z);
        this.boss.setDeltaMovement(Vec3.ZERO);
      }
      if (this.age % 4 == 0) {
        this.ring(
            2.2 - 1.7 * (double) this.age / 30.0,
            this.centerY,
            16,
            new Vector3f(1.0f, 0.25f, 0.18f));
      }
      if (this.age % 6 == 0) {
        this.world.sendParticles(
            ParticleTypes.END_ROD,
            this.origin.x,
            this.centerY,
            this.origin.z,
            5,
            0.5,
            0.7,
            0.5,
            0.025);
      }
    }
    if (this.age == 30) {
      this.world.sendParticles(
          ParticleTypes.FLASH, this.origin.x, this.centerY, this.origin.z, 1, 0.0, 0.0, 0.0, 0.0);
      this.world.sendParticles(
          ParticleTypes.EXPLOSION,
          this.origin.x,
          this.centerY,
          this.origin.z,
          1,
          0.0,
          0.0,
          0.0,
          0.0);
      this.world.sendParticles(
          ParticleTypes.FIREWORK,
          this.origin.x,
          this.centerY,
          this.origin.z,
          28,
          0.9,
          0.7,
          0.9,
          0.12);
      this.world.sendParticles(
          ParticleTypes.END_ROD,
          this.origin.x,
          this.centerY,
          this.origin.z,
          36,
          0.7,
          0.9,
          0.7,
          0.08);
      this.world.playSound(
          null,
          this.origin.x,
          this.centerY,
          this.origin.z,
          SoundEvents.GENERIC_EXPLODE,
          SoundSource.HOSTILE,
          0.5f,
          1.4f);
      this.removeBoss();
    }
    if (this.age > 30 && this.age < 60 && this.age % 5 == 0) {
      this.ring(
          0.6 + (double) (this.age - 30) * 0.025,
          this.origin.y + 0.35,
          20,
          new Vector3f(0.1f, 0.85f, 1.0f));
    }
    if (this.age == 60) {
      this.ring(1.4, this.origin.y + 0.55, 32, new Vector3f(0.1f, 1.0f, 1.0f));
      this.world.sendParticles(
          ParticleTypes.ENCHANT,
          this.origin.x,
          this.origin.y + 1.0,
          this.origin.z,
          24,
          0.7,
          0.8,
          0.7,
          0.12);
      this.world.playSound(
          null,
          this.origin.x,
          this.origin.y,
          this.origin.z,
          SoundEvents.EXPERIENCE_ORB_PICKUP,
          SoundSource.PLAYERS,
          0.6f,
          0.85f);
    }
    return this.age >= 60;
  }

  private void ring(double radius, double y, int points, Vector3f color) {
    DustParticleOptions particle = new DustParticleOptions(color, 1.15f);
    for (int i = 0; i < points; ++i) {
      double angle = Math.PI * 2 * (double) i / (double) points + (double) this.age * 0.08;
      this.world.sendParticles(
          particle,
          this.origin.x + radius * Math.cos(angle),
          y + 0.15 * Math.sin(angle * 2.0 + (double) this.age * 0.1),
          this.origin.z + radius * Math.sin(angle),
          1,
          0.0,
          0.0,
          0.0,
          0.0);
    }
  }

  private void removeBoss() {
    RaidPresentation.clearGlow(this.boss);
    if (!this.boss.isRemoved()) {
      this.boss.discard();
    }
  }

  @Override
  public void close() {
    if (this.closed) {
      return;
    }
    this.closed = true;
    try {
      this.bar.removeAllPlayers();
      this.removeBoss();
    } finally {
      this.chunks.close();
    }
  }
}
