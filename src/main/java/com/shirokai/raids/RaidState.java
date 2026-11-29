package com.shirokai.raids;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

final class RaidState {
  Map<String, ReturnPosition> returns = new HashMap<String, ReturnPosition>();
  Map<String, CaptureGrant> captures = new LinkedHashMap<String, CaptureGrant>();
  Map<String, ArenaExit> arenaExits = new HashMap<String, ArenaExit>();
  RaidRewardJournal.Data modularRewards = new RaidRewardJournal.Data();
  long automaticRaidStarts;
  List<String> catalogRecentNormal = new ArrayList<String>();
  List<String> catalogRecentSpecial = new ArrayList<String>();
  long nextRaid;
  String activeRaid;
  String bossEntity;
  long hp;
  Map<String, Long> damage = new HashMap<String, Long>();
  Map<String, List<Pending>> pending = new HashMap<String, List<Pending>>();
  Set<String> completed = new HashSet<String>();
  Map<String, Pending> uncertain = new HashMap<String, Pending>();
  Map<String, Delivery> deliveries = new HashMap<String, Delivery>();
  RaidArchive archive = new RaidArchive();
  Map<String, LegacyReservationReview.Review> reviews =
      new HashMap<String, LegacyReservationReview.Review>();
  RaidEventState events = new RaidEventState();

  RaidState() {}

  void validate() {
    this.events.validate();
    if (this.automaticRaidStarts < 0L
        || this.catalogRecentNormal == null
        || this.catalogRecentSpecial == null
        || this.catalogRecentNormal.size() > 100
        || this.catalogRecentSpecial.size() > 100
        || Stream.concat(this.catalogRecentNormal.stream(), this.catalogRecentSpecial.stream())
            .anyMatch(s -> s == null || !s.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))) {
      throw new IllegalArgumentException("Histórico automático inválido");
    }
    if (this.modularRewards == null) {
      throw new IllegalArgumentException("Recompensas modulares ausentes");
    }
    this.modularRewards.validate();
    if (this.arenaExits == null) {
      throw new IllegalArgumentException("Retornos automáticos ausentes");
    }
    for (Map.Entry<String, ArenaExit> entry : this.arenaExits.entrySet()) {
      UUID.fromString(entry.getKey());
      ArenaExit arenaExit = entry.getValue();
      if (arenaExit != null
          && arenaExit.deadline >= 0L
          && arenaExit.dimension != null
          && arenaExit.dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")
          && Double.isFinite(arenaExit.x + arenaExit.y + arenaExit.z + arenaExit.radius)
          && !(arenaExit.radius < 8.0)
          && !(arenaExit.radius > 128.0)) continue;
      throw new IllegalArgumentException("Retorno automático inválido");
    }
    if (this.captures == null) {
      throw new IllegalArgumentException("Direitos de captura ausentes");
    }
    HashSet<String> captureKeys = new HashSet<>();
    for (Map.Entry<String, CaptureGrant> entry : this.captures.entrySet()) {
      CaptureGrant captureGrant = entry.getValue();
      if (captureGrant == null || !entry.getKey().equals(captureGrant.id)) {
        throw new IllegalArgumentException("ID de captura inválido");
      }
      captureGrant.validate();
      if (captureKeys.add(captureGrant.raid + ":" + captureGrant.player)) continue;
      throw new IllegalArgumentException("Captura duplicada");
    }
    if (this.returns == null) {
      throw new IllegalArgumentException("Posições de retorno ausentes");
    }
    for (Map.Entry<String, ReturnPosition> entry : this.returns.entrySet()) {
      UUID.fromString(entry.getKey());
      ReturnPosition returnPosition = entry.getValue();
      if (returnPosition != null
          && returnPosition.dimension != null
          && returnPosition.dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")
          && Double.isFinite(returnPosition.x + returnPosition.y + returnPosition.z)
          && Float.isFinite(returnPosition.yaw)
          && Float.isFinite(returnPosition.pitch)) continue;
      throw new IllegalArgumentException("Posição de retorno inválida");
    }
    if (this.archive == null) {
      throw new IllegalArgumentException("Histórico persistente inválido");
    }
    this.archive.validate();
    if (this.reviews == null) {
      throw new IllegalArgumentException("Conferências persistentes inválidas");
    }
    for (Map.Entry<String, LegacyReservationReview.Review> entry : this.reviews.entrySet()) {
      if (entry.getValue() != null && entry.getKey().equals(entry.getValue().reservation()))
        continue;
      throw new IllegalArgumentException("ID de conferência inválido");
    }
    if (this.nextRaid < 0L
        || this.pending == null
        || this.completed == null
        || this.uncertain == null
        || this.damage == null
        || this.deliveries == null) {
      throw new IllegalArgumentException("Estado persistente inválido; restaure um backup");
    }
    HashSet<String> hashSet = new HashSet<String>();
    for (List<Pending> list : this.pending.values()) {
      if (list == null) {
        throw new IllegalArgumentException("Lista de recompensas inválida");
      }
      for (Pending entry : list) {
        RaidState.validate(entry);
        if (hashSet.add(entry.id)) continue;
        throw new IllegalArgumentException("Recompensa duplicada no estado");
      }
    }
    for (Pending pending : this.uncertain.values()) {
      RaidState.validate(pending);
    }
    for (Map.Entry<String, Delivery> entry : this.deliveries.entrySet()) {
      Delivery delivery = entry.getValue();
      if (delivery == null || delivery.player == null) {
        throw new IllegalArgumentException("Reserva inválida");
      }
      UUID.fromString(delivery.player);
      RaidState.validate(delivery.reward);
      UUID.fromString(entry.getKey());
      if (entry.getKey().equals(delivery.reward.id) && hashSet.add(entry.getKey())) continue;
      throw new IllegalArgumentException("Reserva duplicada ou inválida");
    }
  }

  private static void validate(Pending entry) {
    if (entry == null
        || entry.id == null
        || entry.id.isBlank()
        || entry.raid == null
        || entry.item == null
        || entry.count < 1
        || entry.count > 64) {
      throw new IllegalArgumentException("Recompensa persistente inválida");
    }
  }

  static final class ArenaExit {
    long deadline;
    String dimension;
    double x;
    double y;
    double z;
    double radius;

    ArenaExit() {}

    boolean due(long now, String currentDimension, double px, double py, double pz) {
      double dx = px - this.x;
      double dy = py - this.y;
      double dz = pz - this.z;
      return now >= this.deadline
          && this.dimension.equals(currentDimension)
          && dx * dx + dy * dy + dz * dz <= this.radius * this.radius;
    }
  }

  static final class CaptureGrant {
    String id;
    String raid;
    String player;
    RaidConfig.Boss boss;
    ReturnPosition arena;
    int remaining;
    int durationSeconds;
    double chance;
    double radius;
    boolean resolved;
    long expiresAt;

    CaptureGrant() {}

    void validate() {
      UUID.fromString(this.id);
      UUID.fromString(this.raid);
      UUID.fromString(this.player);
      if (this.boss == null
          || this.arena == null
          || this.arena.dimension == null
          || !this.arena.dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")
          || !Double.isFinite(this.arena.x + this.arena.y + this.arena.z)
          || !Float.isFinite(this.arena.yaw + this.arena.pitch)
          || this.remaining < 0
          || this.remaining > 64
          || this.durationSeconds < 10
          || this.durationSeconds > 600
          || !Double.isFinite(this.chance)
          || this.chance <= 0.0
          || this.chance > 1.0
          || !Double.isFinite(this.radius)
          || this.radius < 8.0
          || this.radius > 128.0) {
        throw new IllegalArgumentException("Direito de captura inválido");
      }
      this.boss.validate();
    }
  }

  static final class ReturnPosition {
    String raid;
    String dimension;
    double x;
    double y;
    double z;
    float yaw;
    float pitch;

    ReturnPosition(String dimension, double x, double y, double z, float yaw, float pitch) {
      this.dimension = dimension;
      this.x = x;
      this.y = y;
      this.z = z;
      this.yaw = yaw;
      this.pitch = pitch;
    }
  }

  static final class Pending {
    String id = UUID.randomUUID().toString();
    String raid;
    String item;
    int count;

    Pending(String raid, String item, int count) {
      this.raid = raid;
      this.item = item;
      this.count = count;
    }
  }

  static final class Delivery {
    String player;
    Pending reward;

    Delivery(String player, Pending reward) {
      this.player = player;
      this.reward = reward;
    }
  }
}
