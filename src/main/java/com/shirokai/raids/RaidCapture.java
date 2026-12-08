package com.shirokai.raids;

import com.cobblemon.mod.common.Cobblemon;
import com.cobblemon.mod.common.CobblemonEntities;
import com.cobblemon.mod.common.api.battles.model.PokemonBattle;
import com.cobblemon.mod.common.api.battles.model.actor.BattleActor;
import com.cobblemon.mod.common.api.events.CobblemonEvents;
import com.cobblemon.mod.common.api.moves.Move;
import com.cobblemon.mod.common.api.pokeball.PokeBalls;
import com.cobblemon.mod.common.api.pokeball.catching.CaptureContext;
import com.cobblemon.mod.common.api.pokemon.PokemonProperties;
import com.cobblemon.mod.common.api.storage.party.PlayerPartyStore;
import com.cobblemon.mod.common.battles.BattleBuilder;
import com.cobblemon.mod.common.battles.BattleFormat;
import com.cobblemon.mod.common.battles.BattleRegistry;
import com.cobblemon.mod.common.battles.actor.PlayerBattleActor;
import com.cobblemon.mod.common.battles.pokemon.BattlePokemon;
import com.cobblemon.mod.common.battles.runner.ShowdownService;
import com.cobblemon.mod.common.battles.runner.graal.GraalShowdownService;
import com.cobblemon.mod.common.block.HealingMachineBlock;
import com.cobblemon.mod.common.block.PCBlock;
import com.cobblemon.mod.common.entity.pokeball.EmptyPokeBallEntity;
import com.cobblemon.mod.common.entity.pokemon.PokemonEntity;
import com.cobblemon.mod.common.item.PokeBallItem;
import com.cobblemon.mod.common.net.messages.server.BattleChallengePacket;
import com.cobblemon.mod.common.pokemon.Pokemon;
import com.cobblemon.mod.common.util.PlayerExtensionsKt;
import com.shirokai.raids.core.RaidDamageTracker;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import kotlin.Unit;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.graalvm.polyglot.Value;
import org.slf4j.LoggerFactory;

public final class RaidCapture {
  public static final String BALL_TAG = "shirokai_raid_throw";
  public static final String OWNER_TAG = "shirokai_capture_owner:";
  public static final String TARGET_TAG = "shirokai_raid_capture";
  private static final String ITEM_KEY = "shirokai_capture_grant";
  private final MinecraftServer server;
  private final RaidState state;
  private final Runnable persist;
  private final Map<UUID, Session> sessions = new HashMap<UUID, Session>();
  private final Random random = new Random();

  static CaptureContext animation(boolean success) {
    return new CaptureContext(3, success, false);
  }

  RaidCapture(MinecraftServer server, RaidState state, Runnable persist) {
    this.server = server;
    this.state = state;
    this.persist = persist;
  }

  static boolean isBall(ItemStack stack) {
    CustomData data = stack.get(DataComponents.CUSTOM_DATA);
    return data != null && data.copyTag().contains(ITEM_KEY);
  }

  static boolean protectedEntity(Entity entity) {
    return entity.getTags().contains(TARGET_TAG);
  }

  static boolean locked(Player player) {
    ServerPlayer p;
    return player instanceof ServerPlayer && RaidInventory.locked(p = (ServerPlayer) player);
  }

  static boolean facilityAllowed(boolean legacyPending, boolean captureActive, boolean battling) {
    return !legacyPending && !battling;
  }

  private static boolean canUseFacility(ServerPlayer player) {
    RaidCapture manager = ShirokaiRaids.captureManager();
    if (RaidLegacyInventory.pending(player)) {
      return false;
    }
    PokemonBattle battle = BattleRegistry.getBattleByParticipatingPlayer(player);
    if (battle == null) {
      return true;
    }
    return manager != null && manager.pauseForFacility(player, battle);
  }

  static void register() {
    UseItemCallback.EVENT.register(
        (player, world, hand) -> {
          boolean captureBallRequest;
          ItemStack stack = player.getItemInHand(hand);
          if (!(player instanceof ServerPlayer)) {
            return InteractionResultHolder.pass(stack);
          }
          ServerPlayer p = (ServerPlayer) player;
          if (!RaidCapture.isBall(stack) && !RaidInventory.locked(p)) {
            return InteractionResultHolder.pass(stack);
          }
          RaidCapture manager = ShirokaiRaids.captureManager();
          boolean bl =
              captureBallRequest =
                  hand == InteractionHand.MAIN_HAND
                      && manager != null
                      && manager.active(p.getUUID())
                      && stack.getItem() instanceof PokeBallItem;
          if (RaidCapture.isBall(stack) || captureBallRequest) {
            ShirokaiRaids.throwCaptureBall(p, hand);
            // Send the authoritative count even when vanilla's server-side stack did not change.
            int slot = hand == InteractionHand.MAIN_HAND ? p.getInventory().selected : 40;
            p.connection.send(new net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket(
                -2, 0, slot, p.getInventory().getItem(slot).copy()));
          }
          return InteractionResultHolder.fail(p.getItemInHand(hand));
        });
    UseBlockCallback.EVENT.register(
        (player, world, hand, hit) -> {
          boolean facility;
          if (!RaidCapture.locked(player)) {
            return InteractionResult.PASS;
          }
          Block block = world.getBlockState(hit.getBlockPos()).getBlock();
          boolean bl = facility = block instanceof PCBlock || block instanceof HealingMachineBlock;
          if (player instanceof ServerPlayer) {
            ServerPlayer p = (ServerPlayer) player;
            if (facility && RaidCapture.canUseFacility(p)) {
              return InteractionResult.PASS;
            }
          }
          return InteractionResult.FAIL;
        });
    AttackBlockCallback.EVENT.register(
        (player, world, hand, pos, face) ->
            RaidCapture.locked(player) ? InteractionResult.FAIL : InteractionResult.PASS);
    UseEntityCallback.EVENT.register(
        (player, world, hand, entity, hit) ->
            RaidCapture.locked(player) ? InteractionResult.FAIL : InteractionResult.PASS);
    AttackEntityCallback.EVENT.register(
        (player, world, hand, entity, hit) ->
            RaidCapture.locked(player) ? InteractionResult.FAIL : InteractionResult.PASS);
    CobblemonEvents.THROWN_POKEBALL_HIT.subscribe(
        event -> {
          RaidCapture manager = ShirokaiRaids.captureManager();
          if (!(!RaidCapture.protectedEntity(event.getPokemon())
                  && !event.getPokeBall().getTags().contains(BALL_TAG)
              || manager != null && manager.allowed(event.getPokeBall(), event.getPokemon()))) {
            event.cancel();
            event.getPokeBall().discard();
          }
        });
    CobblemonEvents.POKE_BALL_CAPTURE_CALCULATED.subscribe(
        event -> {
          if (!RaidCapture.protectedEntity(event.getPokemonEntity())
              && !event.getPokeBallEntity().getTags().contains(BALL_TAG)) {
            return;
          }
          RaidCapture manager = ShirokaiRaids.captureManager();
          event.setCaptureResult(new CaptureContext(0, false, false));
          boolean success =
              manager != null
                  && manager.decide(event.getPokeBallEntity(), event.getPokemonEntity());
          event.setCaptureResult(RaidCapture.animation(success));
        });
  }

  void award(
      String raid,
      RaidConfig.Boss boss,
      RaidConfig config,
      List<RaidDamageTracker.Entry> ranking,
      Set<UUID> present,
      long victoryTime) {
    if (!config.capture.enabled) {
      return;
    }
    int rank = 0;
    for (RaidDamageTracker.Entry entry : ranking) {
      ++rank;
      if (!present.contains(entry.player())
          || entry.damage() <= 0L
          || this.state.captures.values().stream()
              .anyMatch(g -> g.raid.equals(raid) && g.player.equals(entry.player().toString())))
        continue;
      RaidState.CaptureGrant grant = new RaidState.CaptureGrant();
      grant.id = UUID.randomUUID().toString();
      grant.raid = raid;
      grant.player = entry.player().toString();
      grant.boss = JsonFiles.copy(boss, RaidConfig.Boss.class);
      grant.arena =
          new RaidState.ReturnPosition(
              config.dimension, config.x, config.y, config.z, config.spawnYaw, config.spawnPitch);
      grant.radius = config.arenaRadius;
      grant.remaining = config.capture.ballsForRank(rank);
      grant.durationSeconds = 120;
      grant.expiresAt = victoryTime + 120000L;
      grant.chance = config.capture.chanceForBoss(boss);
      this.state.captures.put(grant.id, grant);
    }
  }

  boolean anyActive() {
    return !this.sessions.isEmpty();
  }

  boolean active(UUID player) {
    return this.sessions.containsKey(player);
  }

  boolean hasGrant(ServerPlayer player) {
    return this.state.captures.values().stream()
        .anyMatch(
            g -> g.player.equals(player.getUUID().toString()) && !g.resolved && g.remaining > 0);
  }

  void start(ServerPlayer player) {
    if (this.active(player.getUUID())) {
      throw new IllegalStateException(RaidMessages.msg("captura.ja_ativa", new Object[0]));
    }
    RaidState.CaptureGrant grant =
        this.state.captures.values().stream()
            .filter(
                g ->
                    g.player.equals(player.getUUID().toString())
                        && !g.resolved
                        && g.remaining > 0
                        && System.currentTimeMillis() < g.expiresAt)
            .findFirst()
            .orElseThrow(
                () ->
                    new IllegalStateException(
                        RaidMessages.msg("captura.sem_direito", new Object[0])));
    ServerLevel world =
        this.server.getLevel(
            ResourceKey.create(
                Registries.DIMENSION, ResourceLocation.parse(grant.arena.dimension)));
    if (world == null) {
      throw new IllegalStateException(
          RaidMessages.msg("captura.arena_indisponivel", new Object[0]));
    }
    if (!player.isAlive() || player.isPassenger() || player.isCreative() || player.isSpectator()) {
      throw new IllegalStateException(RaidMessages.msg("captura.sobrevivencia", new Object[0]));
    }
    if (BattleRegistry.getBattleByParticipatingPlayer(player) != null) {
      throw new IllegalStateException(RaidMessages.msg("captura.em_batalha", new Object[0]));
    }
    if (!this.state.returns.containsKey(player.getUUID().toString())
        || !grant.raid.equals(this.state.returns.get((Object) player.getUUID().toString()).raid)) {
      throw new IllegalStateException(RaidMessages.msg("captura.sem_direito", new Object[0]));
    }
    if (player.serverLevel() != world
        || player.distanceToSqr(grant.arena.x, grant.arena.y, grant.arena.z)
            > grant.radius * grant.radius) {
      throw new IllegalStateException(RaidMessages.msg("captura.sem_direito", new Object[0]));
    }
    RaidInventory.requireParticipant(player);
    RaidConfig.Boss boss = grant.boss;
    PokemonEntity pokemonEntity =
        PokemonProperties.Companion.parse(
                boss.species
                    + " level="
                    + boss.level
                    + " shiny="
                    + boss.shiny
                    + " uncatchable=no"
                    + (String) (boss.form.isEmpty() ? "" : " form=" + boss.form))
            .createEntity(world);
    RaidEvents.captureIvs(pokemonEntity, boss);
    PokemonEntity entity = pokemonEntity;
    entity.addTag(TARGET_TAG);
    entity.addTag(OWNER_TAG + String.valueOf(player.getUUID()));
    entity.setNoAi(true);
    entity.setInvulnerable(true);
    entity.setPersistenceRequired();
    entity.getEntityData().set(PokemonEntity.getUNBATTLEABLE(), false);
    entity.setCustomName(
        RaidMessages.component(
            RaidMessages.msg(
                "captura.nome", "boss", boss.name, "jogador", player.getGameProfile().getName())));
    entity.setCustomNameVisible(true);
    entity.moveTo(grant.arena.x, grant.arena.y, grant.arena.z, grant.arena.yaw, 0.0f);
    Session session = new Session(player, grant, entity, System.currentTimeMillis());
    this.sessions.put(player.getUUID(), session);
    try {
      RaidPresentation.glow(entity, true);
      world.getChunkAt(entity.blockPosition());
      if (!world.addFreshEntity(entity)) {
        throw new IllegalStateException(
            RaidMessages.msg("captura.arena_indisponivel", new Object[0]));
      }
      this.refreshBalls(player, session);
      this.updateBar(session, System.currentTimeMillis());
      if (this.sessions.get(player.getUUID()) != session) {
        return;
      }
      RaidCapture.tell(
          player,
          "captura.inicio",
          "boss",
          boss.name,
          "quantidade",
          grant.remaining,
          "tempo",
          RaidTime.format(
              Math.max(0L, (grant.expiresAt - System.currentTimeMillis() + 999L) / 1000L)));
    } catch (RuntimeException error) {
      this.close(player, true);
      throw error;
    }
  }

  /*
   * WARNING - Removed try catching itself - possible behaviour change.
   */
  private void beginBattle(Session session, UUID selected) {
    if (session.battle != null) {
      return;
    }
    ServerPlayer player = session.player;
    if (BattleRegistry.getBattleByParticipatingPlayer(player) != null
        || PlayerExtensionsKt.isPartyBusy(player)) {
      return;
    }
    PlayerPartyStore party = Cobblemon.INSTANCE.getStorage().getParty(player);
    Pokemon chosen = party.get(selected);
    if (chosen == null || chosen.getCurrentHealth() <= 0) {
      RaidCapture.tell(player, "textos.selecione_um_pokemon_saudavel_da_sua_equipe", new Object[0]);
      return;
    }
    UUID lead = selected;
    session.starting = true;
    try {
      BattleBuilder.INSTANCE
          .pve(
              player,
              session.target,
              lead,
              BattleFormat.Companion.getGEN_9_SINGLES(),
              false,
              false,
              (float) (session.grant.radius + 16.0),
              party)
          .ifSuccessful(
              battle -> {
                session.battle = battle;
                BattleActor enemy = battle.getSide2().getActors()[0];
                enemy
                    .getActivePokemon()
                    .getFirst()
                    .setBattlePokemon(enemy.getPokemonList().getFirst());
                return Unit.INSTANCE;
              });
    } finally {
      session.starting = false;
    }
    if (session.battle == null) {
      RaidCapture.tell(player, "captura.inicio_recusado", new Object[0]);
    }
  }

  boolean challenge(BattleChallengePacket packet, ServerPlayer player) {
    Entity target = player.level().getEntity(packet.getTargetedEntityId());
    if (target == null || !RaidCapture.protectedEntity(target)) {
      return false;
    }
    Session session = this.sessions.get(player.getUUID());
    if (session == null || session.target != target) {
      RaidCapture.tell(player, "captura.alvo_privado", new Object[0]);
      return true;
    }
    if (System.currentTimeMillis() >= session.ends) {
      this.close(player, Outcome.TIMEOUT);
      return true;
    }
    if (!this.inside(player, session) || !player.isAlive() || session.result != null) {
      return true;
    }
    if (!RaidPermissions.check(player.createCommandSourceStack(), "shirokai.raids.use", true)
        || !RaidPermissions.check(player.createCommandSourceStack(), "shirokai.raids.join", true)) {
      RaidCapture.tell(
          player, "textos.voce_nao_tem_permissao_para_participar_da_raid", new Object[0]);
      return true;
    }
    if (!this.canAimAtOwnCopy(player, session.target)) {
      RaidCapture.tell(player, "textos.aproxime_se_do_boss_para_desafia_lo", new Object[0]);
      return true;
    }
    try {
      this.beginBattle(session, packet.getSelectedPokemonId());
    } catch (RuntimeException error) {
      RaidCapture.tell(player, "captura.inicio_recusado", new Object[0]);
    }
    return true;
  }

  private boolean canAimAtOwnCopy(ServerPlayer player, PokemonEntity target) {
    Vec3 eye = player.getEyePosition();
    Vec3 end =
        eye.add(player.getViewVector(1.0f).scale(Cobblemon.config.getBattleWildMaxDistance()));
    Optional<Vec3> hit = target.getBoundingBox().inflate(target.getPickRadius()).clip(eye, end);
    if (hit.isEmpty()) {
      return false;
    }
    BlockHitResult obstacle =
        player
            .level()
            .clip(
                new ClipContext(
                    eye, hit.get(), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
    return obstacle.getType() == HitResult.Type.MISS;
  }

  private void updateBar(Session session, long now) {
    long remaining = Math.max(0L, session.ends - now);
    session.bar.setName(
        RaidMessages.component(
            RaidMessages.msg(
                "captura.bossbar",
                "boss",
                session.grant.boss.name,
                "tempo",
                RaidTime.format((remaining + 999L) / 1000L),
                "quantidade",
                session.grant.remaining)));
    session.bar.setProgress((float) Math.clamp((double) remaining / 120000.0, 0.0, 1.0));
  }

  boolean allowsBattle(PokemonBattle battle) {
    for (Session session : this.sessions.values()) {
      for (BattleActor actor : battle.getActors()) {
        for (BattlePokemon pokemon : actor.getPokemonList()) {
          if (!pokemon.getEffectedPokemon().getUuid().equals(session.target.getPokemon().getUuid()))
            continue;
          ArrayList ids = new ArrayList();
          battle.getPlayerUUIDs().forEach(ids::add);
          return session.starting
              && ids.size() == 1
              && ((UUID) ids.getFirst()).equals(session.player.getUUID());
        }
      }
    }
    return true;
  }

  void throwBall(ServerPlayer player, InteractionHand hand) {
    PlayerBattleActor actor;
    BattleActor battleActor;
    boolean granted;
    Session session = this.sessions.get(player.getUUID());
    ItemStack stack = player.getItemInHand(hand);
    if (session == null) {
      return;
    }
    boolean bl =
        granted =
            RaidCapture.isBall(stack)
                && session.grant.id.equals(
                    stack.get(DataComponents.CUSTOM_DATA).copyTag().getString(ITEM_KEY));
    if (!(granted
        || hand == InteractionHand.MAIN_HAND && stack.getItem() instanceof PokeBallItem)) {
      return;
    }
    long now = System.currentTimeMillis();
    if (session.result != null
        || session.flight != null
        || now < session.nextThrow
        || session.grant.resolved
        || session.grant.remaining <= 0
        || now >= session.ends) {
      return;
    }
    if (session.battle == null
        || session.battle.getEnded()
        || BattleRegistry.getBattleByParticipatingPlayer(player) != session.battle
        || !((battleActor = session.battle.getSide1().getActors()[0]) instanceof PlayerBattleActor)
        || !(actor = (PlayerBattleActor) battleActor).canFitForcedAction()) {
      return;
    }
    if (!granted) {
      this.refreshBalls(player, session);
    }
    --session.grant.remaining;
    this.persist.run();
    this.refreshBalls(player, session);
    EmptyPokeBallEntity ball =
        new EmptyPokeBallEntity(
            PokeBalls.getPokeBall(),
            player.serverLevel(),
            player,
            CobblemonEntities.EMPTY_POKEBALL);
    ball.addTag(BALL_TAG);
    session.flight = ball;
    session.nextThrow = now + 1000L;
    ball.shootFromRotation(player, player.getXRot(), player.getYRot(), 0.0f, 1.5f, 1.0f);
    if (!player.serverLevel().addFreshEntity(ball)) {
      session.flight = null;
      return;
    }
    ball.getCaptureFuture()
        .whenComplete(
            (success, error) ->
                this.server.execute(
                    () -> {
                      if (this.sessions.get(player.getUUID()) != session) {
                        return;
                      }
                      if (Boolean.TRUE.equals(success)) {
                        session.result = Outcome.CAPTURED;
                        session.finishAt = System.currentTimeMillis() + 1200L;
                      } else if (error != null || session.grant.resolved) {
                        session.result = Outcome.CANCELLED;
                        session.finishAt = System.currentTimeMillis() + 1200L;
                      } else if (session.grant.remaining == 0) {
                        session.result = Outcome.NO_BALLS;
                        session.finishAt = System.currentTimeMillis() + 1200L;
                      } else {
                        session.flight = null;
                        RaidCapture.tell(
                            player, "captura.restantes", "quantidade", session.grant.remaining);
                      }
                    }));
  }

  private boolean allowed(EmptyPokeBallEntity ball, PokemonEntity pokemon) {
    Entity entity = ball.getOwner();
    if (!(entity instanceof ServerPlayer)) {
      return false;
    }
    ServerPlayer player = (ServerPlayer) entity;
    Session session = this.sessions.get(player.getUUID());
    return session != null
        && session.flight == ball
        && session.target == pokemon
        && !session.grant.resolved
        && System.currentTimeMillis() < session.ends
        && this.inside(player, session);
  }

  private boolean decide(EmptyPokeBallEntity ball, PokemonEntity pokemon) {
    boolean success;
    if (!this.allowed(ball, pokemon)) {
      return false;
    }
    Session session = this.sessions.get(ball.getOwner().getUUID());
    boolean bl = success = this.random.nextDouble() < session.grant.chance;
    if (success) {
      session.grant.resolved = true;
      this.persist.run();
    }
    return success;
  }

  private boolean inside(ServerPlayer player, Session session) {
    return player.serverLevel() == session.target.level()
        && player.distanceToSqr(session.grant.arena.x, session.grant.arena.y, session.grant.arena.z)
            <= session.grant.radius * session.grant.radius;
  }

  void tick() {
    this.tick(System.currentTimeMillis());
  }

  void tick(long now) {
    List<RaidState.CaptureGrant> expired =
        this.state.captures.values().stream()
            .filter(
                g -> now >= g.expiresAt && !this.sessions.containsKey(UUID.fromString(g.player)))
            .toList();
    if (!expired.isEmpty()) {
      expired.forEach(g -> this.state.captures.remove(g.id));
      this.persist.run();
      for (RaidState.CaptureGrant grant : expired) {
        ServerPlayer player = this.server.getPlayerList().getPlayer(UUID.fromString(grant.player));
        if (player == null) continue;
        RaidCapture.tell(player, Outcome.TIMEOUT.message, "boss", grant.boss.name);
      }
    }
    for (UUID id : List.copyOf(this.sessions.keySet())) {
      Session session = this.sessions.get(id);
      ServerPlayer player = session.player;
      if (player == null) {
        this.remove(id);
        continue;
      }
      this.updateBar(session, now);
      if (now >= session.ends) {
        this.close(player, Outcome.TIMEOUT);
        continue;
      }
      if (session.result != null) {
        if (now < session.finishAt) continue;
        this.close(player, session.result);
        continue;
      }
      if (this.sessions.get(id) != session) continue;
      if (!player.isAlive() || !this.inside(player, session)) {
        this.close(player, Outcome.LEFT);
        continue;
      }
      if (session.target.isRemoved() && session.flight == null) {
        this.close(player, Outcome.BATTLE_ENDED);
        continue;
      }
      if (session.battle != null && session.battle.getEnded() && session.flight == null) {
        // Keep the capture deadline and ball budget while the player heals/reselects.
        this.pause(session);
        continue;
      }
      if (session.flight == null
          || !session.flight.isRemoved()
          || now < session.nextThrow
          || session.flight.getCaptureFuture().isDone()) continue;
      session.flight = null;
      if (session.grant.remaining != 0 && !session.grant.resolved) continue;
      this.close(player, session.grant.resolved ? Outcome.CANCELLED : Outcome.NO_BALLS);
    }
  }

  void close(ServerPlayer player, boolean forfeit) {
    this.close(player, Outcome.LEFT);
  }

  void close(ServerPlayer player, Outcome reason) {
    Session current = this.sessions.get(player.getUUID());
    if (current != null
        && (current.result == Outcome.CAPTURED
            || current.flight != null
                && current.flight.getCaptureFuture().isDone()
                && !current.flight.getCaptureFuture().isCompletedExceptionally()
                && Boolean.TRUE.equals(current.flight.getCaptureFuture().getNow(false)))) {
      reason = Outcome.CAPTURED;
    }
    Session session = this.remove(player.getUUID());
    RaidState.CaptureGrant pending =
        this.state.captures.values().stream()
            .filter(g -> g.player.equals(player.getUUID().toString()))
            .findFirst()
            .orElse(null);
    try {
      boolean removed =
          this.state.captures.values().removeIf(g -> g.player.equals(player.getUUID().toString()));
      if (removed) {
        this.persist.run();
      }
      RaidInventory.removeRaidBalls(player);
      ShirokaiRaids.inventoryRestored(player);
      if (session != null || pending != null) {
        RaidCapture.tell(
            player,
            reason.message,
            "boss",
            session != null ? session.grant.boss.name : pending.boss.name);
      }
    } catch (Exception error) {
      throw new IllegalStateException("Não foi possível encerrar a captura com segurança.", error);
    }
  }

  private boolean pauseForFacility(ServerPlayer player, PokemonBattle battle) {
    Session session = this.sessions.get(player.getUUID());
    if (session == null
        || session.battle != battle
        || session.flight != null
        || session.result != null
        || session.grant.resolved
        || System.currentTimeMillis() >= session.ends) {
      return false;
    }
    this.pause(session);
    return BattleRegistry.getBattleByParticipatingPlayer(player) == null;
  }

  private void pause(Session session) {
    PokemonBattle battle = session.battle;
    if (battle == null) {
      return;
    }
    try {
      this.syncPP(session);
    } catch (RuntimeException error) {
      LoggerFactory.getLogger("shirokai_raids")
          .warn("Não foi possível sincronizar PP ao pausar captura", error);
    }
    session.battle = null;
    if (!battle.getEnded()) {
      battle.stop();
    }
  }

  private void syncPP(Session session) {
    if (session.battle == null) {
      return;
    }
    ShowdownService showdownService = ShowdownService.Companion.getService();
    if (showdownService instanceof GraalShowdownService) {
      GraalShowdownService graal = (GraalShowdownService) showdownService;
      Value slots =
          graal
              .getContext()
              .eval(
                  "js",
                  "(s=>s?s.battle.sides[0].pokemon.map(p=>({uuid:p.uuid,moves:p.moveSlots.map(m=>({id:m.id,pp:m.pp}))})):[])(battleMap.get('"
                      + String.valueOf(session.battle.getBattleId())
                      + "'))");
      PlayerPartyStore party = Cobblemon.INSTANCE.getStorage().getParty(session.player);
      for (long i = 0L; i < slots.getArraySize(); ++i) {
        Value entry = slots.getArrayElement(i);
        Pokemon pokemon = party.get(UUID.fromString(entry.getMember("uuid").asString()));
        if (pokemon == null) continue;
        Value moves = entry.getMember("moves");
        for (long j = 0L; j < moves.getArraySize(); ++j) {
          Value slot = moves.getArrayElement(j);
          String name = slot.getMember("id").asString();
          int pp = slot.getMember("pp").asInt();
          for (Move move : pokemon.getMoveSet().getMoves()) {
            if (!move.getName().equalsIgnoreCase(name) || pp < 0 || pp > move.getMaxPp()) continue;
            move.setCurrentPp(pp);
          }
        }
      }
    }
  }

  /*
   * WARNING - Removed try catching itself - possible behaviour change.
   */
  private Session remove(UUID id) {
    Session session = this.sessions.remove(id);
    if (session != null) {
      session.bar.removeAllPlayers();
      try {
        this.syncPP(session);
      } catch (RuntimeException error) {
        LoggerFactory.getLogger("shirokai_raids")
            .warn("Não foi possível sincronizar PP ao encerrar captura", error);
      }
      try {
        if (session.battle != null && !session.battle.getEnded()) {
          session.battle.stop();
        }
      } finally {
        if (session.flight != null) {
          session.flight.getSchedulingTracker().clear();
          session.flight.getCaptureFuture().complete(false);
          session.flight.discard();
        }
        session.target.getSchedulingTracker().clear();
        RaidPresentation.clearGlow(session.target);
        session.target.discard();
        session.chunks.close();
      }
    }
    return session;
  }

  void shutdown() {
    for (Session session : List.copyOf(this.sessions.values())) {
      try {
        this.close(session.player, Outcome.CANCELLED);
      } catch (Exception error) {
        LoggerFactory.getLogger("shirokai_raids").error("Falha ao suspender captura", error);
      }
    }
  }

  boolean knownBall(Entity entity) {
    return this.sessions.values().stream().anyMatch(s -> s.flight == entity);
  }

  boolean capturePokemon(UUID id) {
    return this.sessions.values().stream()
        .anyMatch(s -> s.target.getPokemon().getUuid().equals(id));
  }

  boolean knownTarget(Entity entity) {
    return this.sessions.values().stream().anyMatch(s -> s.target == entity);
  }

  private void refreshBalls(ServerPlayer player, Session session) {
    int preferred = -1;
    for (int i = 0; i < 9; ++i) {
      if (!RaidCapture.isBall(player.getInventory().getItem(i))) continue;
      preferred = i;
      break;
    }
    RaidInventory.removeRaidBalls(player);
    if (session.grant.remaining > 0) {
      ItemStack stack =
          new ItemStack(
              BuiltInRegistries.ITEM.get(ResourceLocation.parse("cobblemon:poke_ball")),
              session.grant.remaining);
      CompoundTag data = new CompoundTag();
      data.putString(ITEM_KEY, session.grant.id);
      stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
      stack.set(
          DataComponents.CUSTOM_NAME,
          RaidMessages.component(RaidMessages.msg("captura.bola", new Object[0])));
      int slot = preferred;
      if (slot < 0) {
        for (int i = 0; i < 9; ++i) {
          if (!player.getInventory().getItem(i).isEmpty()) continue;
          slot = i;
          break;
        }
      }
      if (slot < 0) {
        int free = player.getInventory().getFreeSlot();
        if (free < 0) {
          throw new IllegalStateException(
              RaidMessages.msg("captura.sem_espaco_bolas", new Object[0]));
        }
        slot =
            player.getInventory().selected >= 0 && player.getInventory().selected < 9
                ? player.getInventory().selected
                : 0;
        player.getInventory().setItem(free, player.getInventory().getItem(slot));
      }
      player.getInventory().setItem(slot, stack);
      player.getInventory().selected = slot;
    }
    RaidInventory.sync(player);
  }

  static void tell(ServerPlayer player, String key, Object... args) {
    player.sendSystemMessage(RaidMessages.chat(RaidMessages.msg(key, args)));
  }

  private static final class Session {
    final ServerPlayer player;
    final RaidState.CaptureGrant grant;
    final PokemonEntity target;
    final RaidChunkLease chunks;
    final long ends;
    final ServerBossEvent bar;
    Outcome result;
    long finishAt;
    PokemonBattle battle;
    boolean starting;
    EmptyPokeBallEntity flight;
    long nextThrow;

    Session(ServerPlayer player, RaidState.CaptureGrant grant, PokemonEntity target, long now) {
      this.player = player;
      this.grant = grant;
      this.target = target;
      this.ends = grant.expiresAt;
      this.bar =
          new ServerBossEvent(
              Component.empty(), BossEvent.BossBarColor.BLUE, BossEvent.BossBarOverlay.PROGRESS);
      this.bar.addPlayer(player);
      this.chunks =
          new RaidChunkLease(
              player.server.getLevel(((Level) target.level()).dimension()),
              new ChunkPos(target.blockPosition()),
              grant.radius);
    }
  }

  static enum Outcome {
    CAPTURED("captura.sucesso"),
    NO_BALLS("captura.esgotadas"),
    TIMEOUT("captura.tempo_esgotado"),
    LEFT("captura.saiu"),
    BATTLE_ENDED("captura.derrota"),
    CANCELLED("captura.cancelada");

    final String message;

    private Outcome(String message) {
      this.message = message;
    }
  }
}
