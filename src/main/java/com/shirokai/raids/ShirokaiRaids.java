package com.shirokai.raids;

import com.cobblemon.mod.common.Cobblemon;
import com.cobblemon.mod.common.api.battles.model.actor.BattleActor;
import com.cobblemon.mod.common.api.events.CobblemonEvents;
import com.cobblemon.mod.common.api.pokemon.PokemonProperties;
import com.cobblemon.mod.common.battles.BattleRegistry;
import com.cobblemon.mod.common.battles.pokemon.BattlePokemon;
import com.cobblemon.mod.common.entity.pokemon.PokemonEntity;
import com.cobblemon.mod.common.net.messages.server.BattleChallengePacket;
import com.cobblemon.mod.common.util.PlayerExtensionsKt;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.shirokai.raids.core.RaidCombatCoordinator;
import com.shirokai.raids.core.RaidDamageTracker;
import com.shirokai.raids.core.RaidSchedule;
import com.shirokai.raids.core.SafeTeleportSearch;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ShirokaiRaids implements ModInitializer {
  private static ShirokaiRaids instance;
  private static final Logger LOG;
  private final Path configDir =
      FabricLoader.getInstance().getConfigDir().resolve("shirokai-raids");
  private RaidConfig config;
  private RaidCatalogSettings catalogSettings;
  private Map<String, RaidConfig.Boss> bosses;
  private Map<String, RaidConfig.Rewards> rewards;
  private RaidState state;
  private Path statePath;
  private MinecraftServer server;
  private Active active;
  private Victory victory;
  private final ServerBossEvent countdownBar =
      new ServerBossEvent(
          Component.empty(), BossEvent.BossBarColor.BLUE, BossEvent.BossBarOverlay.PROGRESS);
  private boolean healthy;
  private long tick;
  private RewardDelivery rewardDelivery;
  private RaidRewardSettings rewardSettings;
  private RaidRewardJournal modularRewards;
  private RaidCapture captures;
  private final Set<UUID> rewardQueue = new LinkedHashSet<UUID>();
  private final Map<UUID, Long> claimCooldown = new HashMap<UUID, Long>();
  private boolean stopping;
  private final Set<UUID> reconnecting = new HashSet<UUID>();
  private final Map<UUID, ReturnAttempt> returnAttempts = new HashMap<UUID, ReturnAttempt>();
  private final Map<UUID, Long> teleportCooldown = new HashMap<UUID, Long>();
  private final Random random = new Random();

  @Override
  public void onInitialize() {
    instance = this;
    TraditionalRaidBattles.register();
    RaidCapture.register();
    try {
      this.loadConfig();
    } catch (Exception e) {
      throw new IllegalStateException(
          RaidMessages.msg("textos.configuracao_shirokai_raids_invalida", new Object[0]), e);
    }
    ServerLifecycleEvents.SERVER_STARTED.register(this::started);
    ServerLifecycleEvents.SERVER_STOPPING.register(
        s -> {
          this.stopping = true;
          this.cancelVictory();
          if (this.captures != null) {
            this.captures.shutdown();
          }
          this.countdownBar.removeAllPlayers();
          if (this.active != null) {
            this.finish(
                false,
                RaidMessages.msg("textos.servidor_encerrando_raid_cancelada", new Object[0]));
          }
        });
    ServerTickEvents.END_SERVER_TICK.register(s -> this.tick());
    ServerPlayConnectionEvents.JOIN.register(
        (handler, sender, s) -> {
          try {
            RaidLegacyInventory.recover(handler.getPlayer());
          } catch (Exception error) {
            LOG.error("Backup legado preservado", error);
          }
          RaidInventory.removeRaidBalls(handler.getPlayer());
          ShirokaiRaids.recoverReturn(handler.getPlayer(), true);
          this.rewardQueue.add(handler.getPlayer().getUUID());
        });
    ServerPlayerEvents.AFTER_RESPAWN.register(
        (oldPlayer, player, alive) -> {
          if (this.captures != null) {
            this.captures.close(player, true);
          }
          try {
            RaidLegacyInventory.recover(player);
          } catch (Exception error) {
            LOG.error("Backup legado preservado", error);
          }
          RaidInventory.removeRaidBalls(player);
          ShirokaiRaids.recoverReturn(player, true);
        });
    ServerPlayConnectionEvents.DISCONNECT.register(
        (handler, s) -> {
          GuardRaidAccess.invalidate(handler.getPlayer().getUUID());
          this.reconnecting.remove(handler.getPlayer().getUUID());
          this.returnAttempts.remove(handler.getPlayer().getUUID());
          this.countdownBar.removePlayer(handler.getPlayer());
          if (this.victory != null) {
            this.victory.animation.removeViewer(handler.getPlayer());
          }
          if (this.active != null) {
            this.active.battles.leave(handler.getPlayer().getUUID());
          }
          if (this.captures != null) {
            this.captures.close(handler.getPlayer(), true);
          }
          RaidInventory.removeRaidBalls(handler.getPlayer());
        });
    ServerLivingEntityEvents.ALLOW_DAMAGE.register(
        (entity, source, amount) ->
            !this.isBoss(entity.getUUID()) && !RaidCapture.protectedEntity(entity));
    ServerEntityEvents.ENTITY_LOAD.register(
        (entity, world) -> {
          ItemEntity item;
          if (entity instanceof ItemEntity
              && RaidCapture.isBall((item = (ItemEntity) entity).getItem())) {
            entity.discard();
          }
          if (RaidCapture.protectedEntity(entity)
              && (this.captures == null || !this.captures.knownTarget(entity))) {
            RaidPresentation.clearGlow(entity);
            entity.discard();
          }
          if (entity.getTags().contains("shirokai_raid_throw")
              && (this.captures == null || !this.captures.knownBall(entity))) {
            entity.discard();
          }
          if (!(!(entity instanceof PokemonEntity)
              || !entity.getTags().contains("shirokai_raids_boss")
                  && !entity.getTags().contains("shirokai_raid_boss")
              || this.active != null && entity == this.active.boss && world == this.active.world
              || this.victory != null && this.victory.animation.known(entity))) {
            RaidPresentation.clearGlow(entity);
            entity.discard();
          }
        });
    CobblemonEvents.THROWN_POKEBALL_HIT.subscribe(
        event -> {
          if (this.isBoss(event.getPokemon().getUUID())) {
            event.cancel();
          }
        });
    CobblemonEvents.BATTLE_STARTED_PRE.subscribe(
        event -> {
          if (this.captures != null && !this.captures.allowsBattle(event.getBattle())) {
            event.cancel();
            return;
          }
          for (BattleActor actor : event.getBattle().getActors()) {
            for (BattlePokemon bp : actor.getPokemonList()) {
              UUID id = bp.getEffectedPokemon().getUuid();
              if ((this.active == null || !id.equals(this.active.boss.getPokemon().getUuid()))
                  && (this.victory == null || !this.victory.animation.pokemon(id))) continue;
              event.cancel();
              return;
            }
          }
        });
    CommandRegistrationCallback.EVENT.register(
        (dispatcher, registries, environment) -> {
          dispatcher.register(
              Commands.literal("raid")
                  .requires(s -> RaidPermissions.check(s, "shirokai.raids.use", true))
                  .executes(c -> this.raidCommand(c.getSource())));
          LiteralArgumentBuilder admin =
              (LiteralArgumentBuilder)
                  ((LiteralArgumentBuilder)
                          Commands.literal("raidadmin")
                              .requires(
                                  s ->
                                      RaidPermissions.check(
                                          s, "shirokai.raids.admin", s.hasPermission(2))))
                      .executes(
                          c -> this.adminRewardMenu((CommandSourceStack) c.getSource(), null));
          admin.then(
              Commands.literal("menu")
                  .executes(c -> this.adminRewardMenu((CommandSourceStack) c.getSource(), null)));
          admin.then(Commands.literal("recuperar-inventario")
              .then(Commands.argument("jogador", StringArgumentType.word())
                  .executes(c -> this.recoverInventory(c.getSource(),
                      StringArgumentType.getString(c, "jogador")))));
          admin.then(
              ((LiteralArgumentBuilder)
                      Commands.literal("recompensas")
                          .executes(
                              c -> this.adminRewardMenu((CommandSourceStack) c.getSource(), null)))
                  .then(
                      Commands.argument("boss", StringArgumentType.word())
                          .suggests(
                              (c, b) -> {
                                this.adminRewardSource().contexts().stream()
                                    .map(RaidAdminRewardMenu.Context::id)
                                    .filter(id -> !id.isEmpty() && !id.startsWith("@"))
                                    .forEach(b::suggest);
                                return b.buildFuture();
                              })
                          .executes(
                              c ->
                                  this.adminRewardMenu(
                                      (CommandSourceStack) c.getSource(),
                                      StringArgumentType.getString(c, "boss")))));
          admin.then(
              Commands.literal("iniciar")
                  .then(
                      (ArgumentBuilder<CommandSourceStack, ?>)
                          Commands.argument("boss", StringArgumentType.word())
                              .suggests(
                                  (c, b) -> {
                                    this.bosses.keySet().forEach(b::suggest);
                                    return b.buildFuture();
                                  })
                              .executes(
                                  c ->
                                      this.start(
                                          (CommandSourceStack) c.getSource(),
                                          StringArgumentType.getString(c, "boss")))));
          admin.then(
              Commands.literal("parar")
                  .executes(
                      c -> {
                        this.finish(
                            false,
                            RaidMessages.msg(
                                "textos.raid_encerrada_pela_administracao", new Object[0]));
                        return 1;
                      }));
          admin.then(
              Commands.literal("sortear")
                  .executes(
                      c -> {
                        try {
                          this.beginAutomatic();
                          return this.reply(
                              (CommandSourceStack) c.getSource(),
                              "Raid sorteada e iniciada. O ciclo automático foi contabilizado.");
                        } catch (Exception e) {
                          return this.reply(
                              (CommandSourceStack) c.getSource(),
                              "Sorteio recusado: " + e.getMessage());
                        }
                      }));
          admin.then(
              Commands.literal("especial")
                  .executes(c -> this.specialStatus((CommandSourceStack) c.getSource())));
          admin.then(
              Commands.literal("catalogo")
                  .executes(c -> this.catalogStatus((CommandSourceStack) c.getSource())));
          admin.then(
              Commands.literal("setspawn")
                  .executes(c -> this.setSpawn((CommandSourceStack) c.getSource())));
          admin.then(
              Commands.literal("rewardreload")
                  .executes(c -> this.rewardReload((CommandSourceStack) c.getSource())));
          admin.then(
              Commands.literal("rewardstatus")
                  .executes(c -> this.rewardStatus((CommandSourceStack) c.getSource())));
          admin.then(
              Commands.literal("rewardreview")
                  .then(
                      (ArgumentBuilder<CommandSourceStack, ?>)
                          ((RequiredArgumentBuilder)
                                  Commands.argument("transaction", StringArgumentType.word())
                                      .then(
                                          (ArgumentBuilder<CommandSourceStack, ?>)
                                              Commands.literal("confirmar")
                                                  .then(
                                                      (ArgumentBuilder<CommandSourceStack, ?>)
                                                          Commands.argument(
                                                                  "motivo",
                                                                  StringArgumentType.greedyString())
                                                              .executes(
                                                                  c ->
                                                                      this.rewardReview(
                                                                          (CommandSourceStack)
                                                                              c.getSource(),
                                                                          StringArgumentType
                                                                              .getString(
                                                                                  c, "transaction"),
                                                                          true,
                                                                          StringArgumentType
                                                                              .getString(
                                                                                  c, "motivo"))))))
                              .then(
                                  Commands.literal("repetir")
                                      .then(
                                          (ArgumentBuilder<CommandSourceStack, ?>)
                                              Commands.argument(
                                                      "motivo", StringArgumentType.greedyString())
                                                  .executes(
                                                      c ->
                                                          this.rewardReview(
                                                              (CommandSourceStack) c.getSource(),
                                                              StringArgumentType.getString(
                                                                  c, "transaction"),
                                                              false,
                                                              StringArgumentType.getString(
                                                                  c, "motivo")))))));
          admin.then(
              Commands.literal("setentrada")
                  .executes(c -> this.setEntry((CommandSourceStack) c.getSource())));
          admin.then(
              Commands.literal("status")
                  .executes(c -> this.status((CommandSourceStack) c.getSource())));
          admin.then(
              Commands.literal("info")
                  .executes(c -> this.status((CommandSourceStack) c.getSource())));
          admin.then(
              Commands.literal("intervalo")
                  .then(
                      (ArgumentBuilder<CommandSourceStack, ?>)
                          Commands.argument("segundos", IntegerArgumentType.integer(60, 31536000))
                              .executes(
                                  c ->
                                      this.configure(
                                          (CommandSourceStack) c.getSource(),
                                          next -> {
                                            next.intervalSeconds =
                                                IntegerArgumentType.getInteger(c, "segundos");
                                          },
                                          RaidMessages.msg(
                                              "textos.intervalo_salvo", new Object[0])))));
          admin.then(
              Commands.literal("duracao")
                  .then(
                      (ArgumentBuilder<CommandSourceStack, ?>)
                          Commands.argument("segundos", IntegerArgumentType.integer(30, 7200))
                              .executes(
                                  c ->
                                      this.configure(
                                          (CommandSourceStack) c.getSource(),
                                          next -> {
                                            next.durationSeconds =
                                                IntegerArgumentType.getInteger(c, "segundos");
                                          },
                                          RaidMessages.msg(
                                              "textos.duracao_salva", new Object[0])))));
          admin.then(
              Commands.literal("limite")
                  .then(
                      (ArgumentBuilder<CommandSourceStack, ?>)
                          Commands.argument("jogadores", IntegerArgumentType.integer(1, 100))
                              .executes(
                                  c ->
                                      this.configure(
                                          (CommandSourceStack) c.getSource(),
                                          next -> {
                                            next.maxConcurrentPlayers =
                                                IntegerArgumentType.getInteger(c, "jogadores");
                                          },
                                          RaidMessages.msg(
                                              "textos.limite_salvo_capacidade_precisa_de_ensaio_real",
                                              new Object[0])))));
          admin.then(
              Commands.literal("automatico")
                  .then(
                      (ArgumentBuilder<CommandSourceStack, ?>)
                          Commands.argument("ativado", BoolArgumentType.bool())
                              .executes(
                                  c ->
                                      this.configure(
                                          (CommandSourceStack) c.getSource(),
                                          next -> {
                                            next.automaticRaids =
                                                BoolArgumentType.getBool(c, "ativado");
                                          },
                                          RaidMessages.msg(
                                              "textos.agendamento_automatico_atualizado",
                                              new Object[0])))));
          LiteralArgumentBuilder reservations =
              (LiteralArgumentBuilder)
                  ((LiteralArgumentBuilder)
                          Commands.literal("reservas")
                              .requires(
                                  s ->
                                      RaidPermissions.check(
                                          s, "shirokai.raids.reconcile", s.hasPermission(2))))
                      .executes(c -> this.listReservations((CommandSourceStack) c.getSource()));
          for (LegacyReservationReview.Action action : LegacyReservationReview.Action.values()) {
            String label =
                action == LegacyReservationReview.Action.CONFIRM ? "confirmar" : "devolver";
            reservations.then(
                Commands.literal(label)
                    .then(
                        (ArgumentBuilder<CommandSourceStack, ?>)
                            Commands.argument("id", StringArgumentType.string())
                                .suggests(
                                    (c, b) -> {
                                      if (this.state != null) {
                                        this.state.uncertain.keySet().stream()
                                            .sorted()
                                            .limit(100L)
                                            .map(StringArgumentType::escapeIfRequired)
                                            .forEach(b::suggest);
                                      }
                                      return b.buildFuture();
                                    })
                                .then(
                                    (ArgumentBuilder<CommandSourceStack, ?>)
                                        Commands.argument(
                                                "motivo", StringArgumentType.greedyString())
                                            .executes(
                                                c ->
                                                    this.reconcile(
                                                        (CommandSourceStack) c.getSource(),
                                                        StringArgumentType.getString(c, "id"),
                                                        action,
                                                        StringArgumentType.getString(
                                                            c, "motivo"))))));
          }
          admin.then(reservations);
          admin.then(
              Commands.literal("listar")
                  .executes(
                      c ->
                          this.reply(
                              (CommandSourceStack) c.getSource(),
                              String.join((CharSequence) ", ", this.bosses.keySet()))));
          admin.then(
              Commands.literal("reload")
                  .executes(
                      c -> {
                        if (this.active != null || this.victory != null) {
                          return this.reply(
                              (CommandSourceStack) c.getSource(),
                              RaidMessages.msg(
                                  "textos.encerre_a_raid_antes_de_recarregar", new Object[0]));
                        }
                        try {
                          this.loadConfig();
                          return this.reply(
                              (CommandSourceStack) c.getSource(),
                              RaidMessages.msg("textos.configuracoes_recarregadas", new Object[0]));
                        } catch (Exception e) {
                          LOG.error("Falha de configuração", e);
                          return this.reply(
                              (CommandSourceStack) c.getSource(),
                              RaidMessages.msg("config.erro", "erro", e.getMessage()));
                        }
                      }));
          dispatcher.register(admin);
        });
  }

  private void loadConfig() throws IOException {
    JsonFiles.defaultFile(this.configDir.resolve("config.json"), new RaidConfig());
    if (!Files.exists(this.configDir.resolve("bosses"), new LinkOption[0])) {
      JsonFiles.defaultFile(this.configDir.resolve("bosses/rayquaza.json"), new RaidConfig.Boss());
    }
    JsonFiles.defaultFile(
        this.configDir.resolve("rewards/default.json"), RaidConfig.Rewards.defaults());
    RaidConfig next = JsonFiles.read(this.configDir.resolve("config.json"), RaidConfig.class);
    next.validate();
    RaidCatalogSettings nextCatalogSettings =
        RaidCatalogSettings.load(this.configDir.resolve("catalog.json"));
    RaidRewardSettings nextRewardSettings =
        RaidRewardSettings.load(this.configDir.resolve("rewards-v2"));
    Map<String, String> nextMessages = RaidMessages.load(this.configDir.resolve("messages.json"));
    Map<String, RaidConfig.Boss> bossMap =
        RaidBossCatalog.load(this.configDir.resolve("bosses"), nextCatalogSettings.enabled);
    HashMap<String, RaidConfig.Rewards> rewardMap = new HashMap<String, RaidConfig.Rewards>();
    HashSet<String> rewardIds = new HashSet<>();
    bossMap.values().forEach(b -> rewardIds.add(b.rewards));
    if (nextCatalogSettings.enabled) {
      nextCatalogSettings.profiles.values().forEach(p -> rewardIds.add(p.rewards));
    }
    for (String id : rewardIds) {
      RaidConfig.Rewards table =
          JsonFiles.read(
              this.configDir.resolve("rewards/" + id + ".json"), RaidConfig.Rewards.class);
      table.validate();
      rewardMap.put(id, table);
    }
    if (this.server != null) {
      this.validateRewardItems(rewardMap);
      this.validateDestinations(next);
    }
    this.config = next;
    this.bosses = bossMap;
    this.rewards = rewardMap;
    this.rewardSettings = nextRewardSettings;
    this.catalogSettings = nextCatalogSettings;
    RaidMessages.install(nextMessages);
  }

  private void validateRewardItems(Map<String, RaidConfig.Rewards> tables) {
    for (Map.Entry<String, RaidConfig.Rewards> table : tables.entrySet()) {
      for (RaidConfig.Reward drop : table.getValue().configuredItems()) {
        if (BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(drop.item))) continue;
        throw new IllegalArgumentException(
            RaidMessages.msg("textos.item_inexistente_na_tabela", new Object[0])
                + table.getKey()
                + ": "
                + drop.item);
      }
    }
  }

  private void validateDestinations(RaidConfig next) {
    if (next.spawnConfigured) {
      this.validateDestination(next.dimension, next.y);
    }
    if (next.entry.configured) {
      this.validateDestination(next.entry.dimension, next.entry.y);
    }
  }

  private void validateDestination(String dimension, double y) {
    ServerLevel world =
        this.server.getLevel(
            ResourceKey.create(Registries.DIMENSION, ResourceLocation.parse(dimension)));
    if (world == null
        || y <= (double) world.getMinBuildHeight()
        || y + 2.0 >= (double) world.getMaxBuildHeight()) {
      throw new IllegalArgumentException(
          RaidMessages.msg("textos.destino_invalido", new Object[0])
              + dimension
              + RaidMessages.msg("textos.y", new Object[0])
              + y);
    }
  }

  private void started(MinecraftServer server) {
    this.server = server;
    this.stopping = false;
    this.statePath =
        server.getWorldPath(LevelResource.ROOT).resolve("data/shirokai-raids/state.json");
    try {
      this.validateRewardItems(this.rewards);
      this.validateDestinations(this.config);
      RaidState loaded =
          Files.exists(this.statePath, new LinkOption[0])
              ? JsonFiles.read(this.statePath, RaidState.class)
              : new RaidState();
      loaded.validate();
      this.state = loaded;
      this.state.captures.clear();
      this.state.archive.complete(
          RaidArchive.Outcome.INTERRUPTED, System.currentTimeMillis(), Map.of());
      this.state.activeRaid = null;
      this.state.bossEntity = null;
      if (this.state.nextRaid == 0L
          || this.state.nextRaid < System.currentTimeMillis()
              && this.config.restartPolicy.equals("SKIP_MISSED")) {
        this.state.nextRaid =
            RaidSchedule.next(System.currentTimeMillis(), this.config.intervalSeconds);
      }
      this.healthy = true;
      this.save();
      this.rewardDelivery = new RewardDelivery(this.state, this::save);
      this.captures = new RaidCapture(server, this.state, this::save);
      this.modularRewards =
          new RaidRewardJournal(
              this.state.modularRewards, this::save, server, line -> LOG.info("{}", line));
      this.modularRewards.register(
          "currency", new ImpactorRaidRewards(() -> this.rewardSettings.integrations.impactor));
      this.modularRewards.register(
          "fragment", new CratesRaidRewards(server, () -> this.rewardSettings.integrations.crates));
      for (RaidRewardHandler.Provider provider :
          FabricLoader.getInstance()
              .getEntrypoints("shirokai_raids:rewards", RaidRewardHandler.Provider.class)) {
        provider.register(this.modularRewards::register);
      }
      this.modularRewards.register("item", new ItemRaidRewards(server));
      RaidRewardDispatch.configure(this.modularRewards, server);
      this.modularRewards.recover();
      this.rewardQueue.clear();
    } catch (Exception e) {
      this.healthy = false;
      LOG.error("Raids desativadas: falha ao carregar estado; arquivo preservado", e);
    }
  }

  private void save() {
    if (!this.healthy) {
      throw new IllegalStateException(
          RaidMessages.msg("textos.persistencia_indisponivel", new Object[0]));
    }
    try {
      JsonFiles.write(this.statePath, this.state);
    } catch (IOException e) {
      this.healthy = false;
      throw new IllegalStateException(
          RaidMessages.msg(
              "textos.falha_ao_persistir_raids_desativadas_para_proteger_recompensas",
              new Object[0]),
          e);
    }
  }

  public static boolean tryChallenge(BattleChallengePacket packet, ServerPlayer player) {
    ShirokaiRaids mod = instance;
    if (mod != null && mod.captures != null && mod.captures.challenge(packet, player)) {
      return true;
    }
    if (mod == null
        || mod.active == null
        || player.level().getEntity(packet.getTargetedEntityId()) != mod.active.boss) {
      return false;
    }
    try {
      if (mod.captures != null && mod.captures.active(player.getUUID())) {
        throw new IllegalStateException(RaidMessages.msg("captura.ja_ativa", new Object[0]));
      }
      if (!(mod.healthy
          && mod.joinedCurrentRaid(player)
          && mod.inArena(player)
          && mod.active.health.current() != 0L
          && mod.active.boss.canBattle(player))) {
        throw new IllegalStateException(
            RaidMessages.msg(
                "textos.a_raid_nao_esta_disponivel_para_voce_neste_momento", new Object[0]));
      }
      if (!RaidPermissions.check(player.createCommandSourceStack(), "shirokai.raids.use", true)
          || !RaidPermissions.check(
              player.createCommandSourceStack(), "shirokai.raids.join", true)) {
        throw new IllegalStateException(
            RaidMessages.msg(
                "textos.voce_nao_tem_permissao_para_participar_da_raid", new Object[0]));
      }
      if (!PlayerExtensionsKt.canInteractWith(
          player, mod.active.boss, Cobblemon.config.getBattleWildMaxDistance())) {
        throw new IllegalStateException(
            RaidMessages.msg("textos.aproxime_se_do_boss_para_desafia_lo", new Object[0]));
      }
      RaidInventory.requireParticipant(player);
      mod.active.battles.challenge(player, packet.getSelectedPokemonId());
      mod.state.archive.current.participants.put(
          player.getUUID().toString(), player.getGameProfile().getName());
      mod.snapshot();
    } catch (RuntimeException error) {
      if (!mod.healthy && mod.active != null) {
        mod.cleanup(mod.active);
      }
      player.sendSystemMessage(
          RaidMessages.chat(
              error.getMessage() == null
                  ? RaidMessages.msg("textos.nao_foi_possivel_iniciar_a_batalha", new Object[0])
                  : error.getMessage()));
      LOG.debug("Desafio de raid recusado", error);
    }
    return true;
  }

  public static boolean blockCommand(CommandSourceStack source, String command) {
    ShirokaiRaids mod = instance;
    if (mod == null
        || mod.state == null
        || !source.isPlayer()
        || !mod.state.returns.containsKey(source.getPlayer().getUUID().toString())
            && !RaidInventory.locked(source.getPlayer())
        || ShirokaiRaids.recoveryAuthentication(source.getPlayer().getUUID(), command)
        || RaidCommands.allowedDuringRaid(command)
        || RaidAdminRewardMenu.allowedCommand(command)
            && RaidAdminRewardMenu.allowed(source.getPlayer())) {
      return false;
    }
    source.sendFailure(RaidMessages.chat(RaidMessages.msg("comandos.bloqueados", new Object[0])));
    return true;
  }

  private boolean isBoss(UUID uuid) {
    return this.active != null && this.active.boss.getUUID().equals(uuid)
        || this.victory != null && this.victory.animation.known(uuid);
  }

  private int reply(CommandSourceStack source, String text) {
    source.sendSuccess(() -> RaidMessages.chat(text), false);
    return 1;
  }

  private void broadcast(String text) {
    this.server.getPlayerList().broadcastSystemMessage(RaidMessages.chat(text), false);
  }

  private int info(CommandSourceStack source) {
    if (!this.healthy) {
      return this.reply(
          source,
          RaidMessages.msg(
              "textos.raids_indisponiveis_verifique_os_logs_de_persistencia", new Object[0]));
    }
    if (this.active == null && !this.config.automaticRaids) {
      return this.reply(
          source,
          RaidMessages.msg(
              "textos.raids_automaticas_desativadas_aguarde_um_evento_manual", new Object[0]));
    }
    return this.reply(
        source,
        this.active == null
            ? RaidMessages.msg(
                "raid.proxima",
                "tempo",
                RaidTime.format(
                    Math.max(0L, (this.state.nextRaid - System.currentTimeMillis()) / 1000L)))
            : RaidMessages.msg(
                "raid.estado",
                "boss",
                this.active.definition.name,
                "vida",
                this.active.health.current(),
                "vida_maxima",
                this.active.health.maximum(),
                "tempo",
                RaidTime.format(
                    Math.max(0L, (this.active.ends - System.currentTimeMillis()) / 1000L))));
  }

  static void openOverviewMenu(ServerPlayer player) {
    if (instance != null) instance.raidCommand(player.createCommandSourceStack());
  }

  private int raidCommand(CommandSourceStack source) {
    if (!source.isPlayer()) {
      return this.info(source);
    }
    ServerPlayer player = source.getPlayer();
    RaidOverviewMenu.open(
        player, this::overview, () -> this.arenaStatus(player),
        this.healthy ? this.state.events.vote : null,
        (vote, index) -> {
          if (this.state.events.vote == vote) {
            RaidEvents.execute(player.createCommandSourceStack(), "votar", Integer.toString(index + 1));
          }
          this.raidCommand(player.createCommandSourceStack());
        },
        () -> {
          if (this.state.returns.containsKey(player.getUUID().toString())) this.leave(player.createCommandSourceStack());
          else this.join(player.createCommandSourceStack());
        },
        () -> this.raidCommand(player.createCommandSourceStack()),
        () -> {
          if (this.healthy) RaidPlayerView.openFirst(player, this.state, ZoneId.of(this.config.menuTimeZone), () -> this.healthy);
          else player.sendSystemMessage(Component.literal("Registros da raid indisponíveis."));
        });
    return 1;
  }

  private RaidOverviewMenu.ArenaStatus arenaStatus(ServerPlayer player) {
    if (this.state.returns.containsKey(player.getUUID().toString())) {
      return this.returnDue(player)
          ? RaidOverviewMenu.ArenaStatus.RECOVERING
          : RaidOverviewMenu.ArenaStatus.JOINED;
    }
    if (!this.healthy) return RaidOverviewMenu.ArenaStatus.UNAVAILABLE;
    Active raid = this.active;
    if (raid == null) return RaidOverviewMenu.ArenaStatus.WAITING;
    if (raid.boss.isRemoved()
        || !raid.boss.isAlive()
        || this.server.getLevel(raid.world.dimension()) != raid.world
        || !RaidPermissions.check(player.createCommandSourceStack(), "shirokai.raids.join", true)) {
      return RaidOverviewMenu.ArenaStatus.UNAVAILABLE;
    }
    return RaidOverviewMenu.ArenaStatus.OPEN;
  }

  private List<String> overview() {
    ArrayList<String> lines = new ArrayList<String>();
    if (!this.healthy) {
      lines.add(RaidMessages.msg("textos.raids_temporariamente_indisponiveis", new Object[0]));
    } else if (this.active == null) {
      lines.add(
          this.config.automaticRaids
              ? RaidMessages.msg(
                  "raid.proxima",
                  "tempo",
                  RaidTime.format(
                      Math.max(0L, (this.state.nextRaid - System.currentTimeMillis()) / 1000L)))
              : RaidMessages.msg("textos.aguardando_evento_manual", new Object[0]));
    } else {
      lines.add(RaidMessages.msg("menu.boss", "boss", this.active.definition.name));
      lines.add(
          RaidMessages.msg(
              "menu.vida",
              "vida",
              this.active.health.current(),
              "vida_maxima",
              this.active.health.maximum()));
      lines.add(
          RaidMessages.msg(
              "menu.tempo",
              "tempo",
              RaidTime.format(
                  Math.max(0L, (this.active.ends - System.currentTimeMillis()) / 1000L))));
      lines.add(
          RaidMessages.msg(
              "menu.combatentes",
              "jogadores",
              this.active.health.snapshot().activeSessions(),
              "limite",
              this.config.maxConcurrentPlayers));
    }
    var last = this.state.archive.history.values().stream().flatMap(List::stream)
        .max(java.util.Comparator.comparingLong(RaidArchive.History::ended));
    if (this.healthy && this.active != null) {
      lines.add(this.config.automaticRaids
          ? "Próxima raid: após o evento atual."
          : RaidMessages.msg("textos.aguardando_evento_manual"));
    }
    lines.add("");
    if (last.isPresent()) {
      var raid = last.get();
      var date = java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm")
          .withZone(ZoneId.of(this.config.menuTimeZone));
      String result = switch (raid.outcome()) {
        case VICTORY -> "Vitória";
        case TIMEOUT -> "Tempo esgotado";
        case CANCELLED -> "Cancelada";
        case INTERRUPTED -> "Interrompida";
      };
      lines.add("Última raid: " + raid.boss());
      String duration = RaidTime.format(Math.max(0L, (raid.ended() - raid.started()) / 1000L));
      lines.add(result + " · " + date.format(java.time.Instant.ofEpochMilli(raid.ended())));
      lines.add("Duração: " + duration);
    } else {
      lines.add("Última raid: sem registro.");
    }
    lines.add("");
    lines.add("Na arena, envie seu Pokémon e aperte R para desafiar o boss.");
    return lines;
  }

  private int teleportToArena(CommandSourceStack source) {
    float pitch;
    float yaw;
    Vec3 destination;
    if (!this.healthy || this.active == null) {
      return this.info(source);
    }
    if (!source.isPlayer()) {
      return this.info(source);
    }
    if (!RaidPermissions.check(source, "shirokai.raids.join", true)) {
      source.sendFailure(
          RaidMessages.chat(
              RaidMessages.msg(
                  "textos.voce_nao_tem_permissao_para_entrar_na_arena", new Object[0])));
      return 0;
    }
    ServerPlayer player = source.getPlayer();
    if (!RaidAuthentication.ready(player)) {
      return this.reply(source, "Faça login antes de entrar na raid.");
    }
    if (!player.isAlive()
        || player.isSpectator()
        || player.isPassenger()
        || BattleRegistry.getBattleByParticipatingPlayer(player) != null) {
      source.sendFailure(
          RaidMessages.chat(
              RaidMessages.msg(
                  "textos.encerre_sua_batalha_e_saia_de_veiculos_antes_de_usar_raid",
                  new Object[0])));
      return 0;
    }
    if (this.tick < this.teleportCooldown.getOrDefault(player.getUUID(), 0L)) {
      source.sendFailure(
          RaidMessages.chat(
              RaidMessages.msg("textos.aguarde_cinco_segundos_entre_teleportes", new Object[0])));
      return 0;
    }
    Active raid = this.active;
    if (raid.boss.isRemoved()
        || !raid.boss.isAlive()
        || this.server.getLevel(raid.world.dimension()) != raid.world) {
      source.sendFailure(
          RaidMessages.chat(RaidMessages.msg("textos.a_arena_nao_esta_disponivel", new Object[0])));
      return 0;
    }
    ServerLevel destinationWorld = raid.world;
    if (this.config.entry.configured) {
      destinationWorld =
          this.server.getLevel(
              ResourceKey.create(
                  Registries.DIMENSION, ResourceLocation.parse(this.config.entry.dimension)));
      destination = new Vec3(this.config.entry.x, this.config.entry.y, this.config.entry.z);
      if (destinationWorld == null
          || !destinationWorld.getWorldBorder().isWithinBounds(BlockPos.containing(destination))) {
        source.sendFailure(
            RaidMessages.chat(RaidMessages.msg("entrada.indisponivel", new Object[0])));
        return 0;
      }
      destinationWorld.getChunkAt(BlockPos.containing(destination));
      if (!this.safeBodyAt(
          destinationWorld,
          player,
          destination,
          destinationWorld == raid.world ? raid.boss : null,
          true)) {
        source.sendFailure(
            RaidMessages.chat(RaidMessages.msg("entrada.indisponivel", new Object[0])));
        return 0;
      }
      yaw = this.config.entry.yaw;
      pitch = this.config.entry.pitch;
    } else {
      Optional<SafeTeleportSearch.Spot> spot =
          SafeTeleportSearch.find(
              raid.boss.getX(),
              raid.center.y,
              raid.boss.getZ(),
              this.config.arenaRadius,
              player.getUUID().hashCode(),
              candidate -> this.safeSpot(raid, player, (SafeTeleportSearch.Spot) candidate));
      if (spot.isEmpty()) {
        source.sendFailure(
            RaidMessages.chat(
                RaidMessages.msg(
                    "textos.nao_ha_um_local_seguro_e_carregado_proximo_ao_boss_avise_a_administracao",
                    new Object[0])));
        return 0;
      }
      SafeTeleportSearch.Spot target = spot.get();
      destination = new Vec3((double) target.x() + 0.5, target.feetY(), (double) target.z() + 0.5);
      yaw =
          (float)
              (Math.toDegrees(
                      Math.atan2(
                          raid.boss.getZ() - destination.z, raid.boss.getX() - destination.x))
                  - 90.0);
      pitch = 0.0f;
    }
    String key = player.getUUID().toString();
    if (this.captures != null && this.captures.active(player.getUUID())) {
      return this.reply(source, RaidMessages.msg("captura.ja_ativa", new Object[0]));
    }
    if (this.state.returns.containsKey(key)) {
      return this.reply(
          source,
          RaidMessages.msg(
              "textos.voce_ja_entrou_use_raid_sair_antes_de_entrar_novamente", new Object[0]));
    }
    if (!raid.rewardParticipants.contains(player.getUUID())
        && !RaidRewardJournal.hasCapacity(
            raid.rewardPendingAtStart,
            raid.rewardParticipants.size() + 1,
            raid.rewardSettings.integrations)) {
      return this.reply(
          source, "Não há capacidade para novas recompensas nesta raid. Avise a administração.");
    }
    try {
      RaidLegacyInventory.recover(player);
      if (RaidSessionInventory.data(player) != null) {
        RaidSessionInventory.flush(player);
        if (RaidSessionInventory.data(player) != null)
          throw new IOException("Itens pendentes aguardam espaço no inventário; libere espaço e tente novamente.");
      }
      RaidInventory.requireEmpty(player);
    } catch (IOException error) {
      LOG.warn("Recuperação do inventário pendente para {}", player.getUUID(), error);
      this.recordInventoryProblem(player, error);
      return this.reply(source, "Entrada suspensa: " + error.getMessage()
          + " Diagnóstico em config/shirokai-raids/inventory-recovery/.");
    } catch (IllegalStateException error) {
      return this.reply(source, error.getMessage());
    }
    this.state.returns.put(
        key,
        new RaidState.ReturnPosition(
            player.serverLevel().dimension().location().toString(),
            player.getX(),
            player.getY(),
            player.getZ(),
            player.getYRot(),
            player.getXRot()));
    this.state.returns.get((Object) key).raid = raid.id;
    this.save();
    try {
      RaidSessionInventory.store(player);
    } catch (Exception error) {
      this.reconnecting.add(player.getUUID());
      return this.reply(source, "Entrada suspensa; seus itens foram preservados para recuperação.");
    }
    boolean entered;
    try {
      entered =
          GuardRaidAccess.teleport(
              player,
              destinationWorld,
              destination.x,
              destination.y,
              destination.z,
              yaw,
              pitch,
              raid.id);
    } catch (Exception error) {
      this.reconnecting.add(player.getUUID());
      return this.reply(source, "Teleporte suspenso; aguardando recuperar seus itens e retorno.");
    }
    if (!entered) {
      try {
        RaidSessionInventory.restore(player);
      } catch (Exception error) {
        this.reconnecting.add(player.getUUID());
        return this.reply(source, "Entrada recusada; aguardando recuperar seus itens.");
      }
      this.state.returns.remove(key);
      this.save();
      try {
        RaidSessionInventory.flush(player);
      } catch (Exception error) {
        LOG.warn("Inventário preservado", error);
      }
      return this.reply(
          source, "Entrada bloqueada pela proteção da região. Avise a administração.");
    }
    raid.rewardParticipants.add(player.getUUID());
    this.teleportCooldown.put(player.getUUID(), this.tick + 100L);
    player.fallDistance = 0.0f;
    if (this.inArena(player)) {
      raid.bar.addPlayer(player);
    }
    return this.reply(
        source,
        RaidMessages.msg(
            "textos.voce_chegou_a_arena_envie_seu_pokemon_e_desafie_o_boss_com_r_para_escolher_",
            new Object[0]));
  }

  private boolean safeSpot(Active raid, ServerPlayer player, SafeTeleportSearch.Spot spot) {
    ServerLevel world = raid.world;
    BlockPos feet = new BlockPos(spot.x(), spot.feetY(), spot.z());
    if (new Vec3((double) spot.x() + 0.5, spot.feetY(), (double) spot.z() + 0.5)
                .distanceToSqr(raid.center)
            > this.config.arenaRadius * this.config.arenaRadius
        || spot.feetY() <= world.getMinBuildHeight()
        || (float) spot.feetY() + player.getBbHeight() >= (float) world.getMaxBuildHeight()
        || !world.hasChunkAt(feet)
        || !world.getWorldBorder().isWithinBounds(feet)) {
      return false;
    }
    return this.safeBody(world, player, feet, raid.boss);
  }

  private boolean safeBody(ServerLevel world, ServerPlayer player, BlockPos feet, Entity boss) {
    return this.safeBodyAt(
        world,
        player,
        new Vec3((double) feet.getX() + 0.5, feet.getY(), (double) feet.getZ() + 0.5),
        boss);
  }

  private boolean safeBodyAt(ServerLevel world, ServerPlayer player, Vec3 position, Entity boss) {
    return this.safeBodyAt(world, player, position, boss, false);
  }

  private boolean safeBodyAt(
      ServerLevel world, ServerPlayer player, Vec3 position, Entity boss, boolean allowPlayers) {
    BlockPos feet = BlockPos.containing(position);
    if (feet.getY() <= world.getMinBuildHeight()
        || (float) feet.getY() + player.getBbHeight() >= (float) world.getMaxBuildHeight()
        || !world.hasChunkAt(feet)
        || !world.getWorldBorder().isWithinBounds(feet)) {
      return false;
    }
    BlockPos floor = feet.below();
    AABB body =
        AABB.ofSize(
            new Vec3(position.x, position.y + (double) player.getBbHeight() / 2.0, position.z),
            player.getBbWidth(),
            player.getBbHeight(),
            player.getBbWidth());
    AABB support = new AABB(body.minX, body.minY - 0.0625, body.minZ,
        body.maxX, body.minY, body.maxZ);
    if (!world.getBlockState(floor).isFaceSturdy(world, floor, Direction.UP)
        && !world.getBlockCollisions(player, support).iterator().hasNext()) {
      return false;
    }
    for (BlockPos pos : List.of(floor, feet, feet.above())) {
      BlockState state = world.getBlockState(pos);
      if (state.getFluidState().isEmpty()
          && !state.is(Blocks.MAGMA_BLOCK)
          && !state.is(Blocks.CACTUS)
          && !state.is(Blocks.CAMPFIRE)
          && !state.is(Blocks.SOUL_CAMPFIRE)
          && !state.is(Blocks.FIRE)
          && !state.is(Blocks.SOUL_FIRE)
          && !state.is(Blocks.SWEET_BERRY_BUSH)
          && !state.is(Blocks.WITHER_ROSE)
          && !state.is(Blocks.POWDER_SNOW)) continue;
      return false;
    }
    return body.minX >= world.getWorldBorder().getMinX()
        && body.maxX <= world.getWorldBorder().getMaxX()
        && body.minZ >= world.getWorldBorder().getMinZ()
        && body.maxZ <= world.getWorldBorder().getMaxZ()
        && world.noCollision(player, body)
        && (boss == null || !boss.getBoundingBox().inflate(2.0).intersects(body))
        && world
            .getEntities(
                player,
                body,
                entity ->
                    entity.isAlive()
                        && entity.isPickable()
                        && (!allowPlayers || !(entity instanceof ServerPlayer)))
            .isEmpty();
  }

  /*
   * WARNING - Removed try catching itself - possible behaviour change.
   */
  private void cleanup(Active raid) {
    GuardRaidAccess.end(raid.id);
    try {
      if (raid.battles != null) {
        raid.battles.close();
      }
    } finally {
      try {
        raid.bar.removeAllPlayers();
        RaidPresentation.clearGlow(raid.boss);
        raid.boss.discard();
      } finally {
        if (raid.chunks != null) {
          raid.chunks.close();
        }
        if (this.active == raid) {
          this.active = null;
        }
      }
    }
  }

  private int setSpawn(CommandSourceStack source) {
    try {
      ServerPlayer player = source.getPlayerOrException();
      return this.configure(
          source,
          next -> {
            next.dimension = player.serverLevel().dimension().location().toString();
            next.x = player.getX();
            next.y = player.getY();
            next.z = player.getZ();
            next.spawnConfigured = true;
            next.spawnYaw = player.getYRot();
            next.spawnPitch = player.getXRot();
          },
          RaidMessages.msg(
              "textos.arena_configurada_mantenha_o_local_acessivel_e_livre_de_construcoes",
              new Object[0]));
    } catch (Exception e) {
      return this.reply(
          source,
          RaidMessages.msg("textos.nao_foi_possivel_salvar_a_arena", new Object[0])
              + e.getMessage());
    }
  }

  private int setEntry(CommandSourceStack source) {
    try {
      ServerPlayer player = source.getPlayerOrException();
      if (!this.safeBodyAt(player.serverLevel(), player, player.position(), null, true)) {
        return this.reply(source, RaidMessages.msg("entrada.insegura", new Object[0]));
      }
      return this.configure(
          source,
          next -> {
            next.entry.configured = true;
            next.entry.dimension = player.serverLevel().dimension().location().toString();
            next.entry.x = player.getX();
            next.entry.y = player.getY();
            next.entry.z = player.getZ();
            next.entry.yaw = player.getYRot();
            next.entry.pitch = player.getXRot();
          },
          RaidMessages.msg("entrada.salva", new Object[0]));
    } catch (Exception e) {
      return this.reply(source, RaidMessages.msg("entrada.erro", new Object[0]) + e.getMessage());
    }
  }

  private int configure(CommandSourceStack source, Consumer<RaidConfig> change, String message) {
    if (this.active != null || this.victory != null) {
      return this.reply(
          source,
          RaidMessages.msg("textos.encerre_a_raid_antes_de_alterar_a_configuracao", new Object[0]));
    }
    try {
      RaidConfig next = JsonFiles.copy(this.config, RaidConfig.class);
      change.accept(next);
      next.validate();
      this.validateDestinations(next);
      JsonFiles.write(this.configDir.resolve("config.json"), next);
      boolean reschedule =
          this.config.intervalSeconds != next.intervalSeconds
              || this.config.automaticRaids != next.automaticRaids;
      this.config = next;
      if (reschedule && this.healthy) {
        this.state.nextRaid =
            RaidSchedule.next(System.currentTimeMillis(), this.config.intervalSeconds);
        this.save();
      }
      return this.reply(source, message);
    } catch (Exception error) {
      LOG.error("Falha ao atualizar configuração", error);
      source.sendFailure(
          RaidMessages.chat(
              RaidMessages.msg("textos.configuracao_nao_concluida", new Object[0])
                  + error.getMessage()));
      return 0;
    }
  }

  private int status(CommandSourceStack source) {
    this.reply(
        source,
        RaidMessages.msg("textos.persistencia", new Object[0])
            + (this.healthy
                ? RaidMessages.msg("textos.disponivel", new Object[0])
                : RaidMessages.msg("textos.indisponivel", new Object[0]))
            + RaidMessages.msg("textos.automatico", new Object[0])
            + this.config.automaticRaids
            + RaidMessages.msg("textos.intervalo", new Object[0])
            + RaidTime.format(this.config.intervalSeconds)
            + RaidMessages.msg("textos.duracao", new Object[0])
            + RaidTime.format(this.config.durationSeconds)
            + RaidMessages.msg("textos.limite", new Object[0])
            + this.config.maxConcurrentPlayers);
    this.reply(
        source,
        RaidMessages.msg("textos.arena", new Object[0])
            + (String)
                (this.config.spawnConfigured
                    ? this.config.dimension
                        + " "
                        + this.config.x
                        + ", "
                        + this.config.y
                        + ", "
                        + this.config.z
                    : RaidMessages.msg("textos.use_raidadmin_setspawn", new Object[0]))
            + RaidMessages.msg("entrada.rotulo", new Object[0])
            + (this.config.entry.configured
                ? this.config.entry.dimension
                : RaidMessages.msg("entrada.comando", new Object[0])));
    if (this.active != null) {
      this.reply(
          source,
          RaidMessages.msg("textos.evento", new Object[0])
              + this.active.id
              + RaidMessages.msg("textos.sessoes", new Object[0])
              + this.active.health.snapshot().activeSessions()
              + RaidMessages.msg("textos.raio_do_ticket", new Object[0])
              + this.active.chunks.radius()
              + " chunks");
    }
    if (this.state != null) {
      this.reply(
          source,
          RaidMessages.msg("textos.pendencias", new Object[0])
              + this.state.pending.values().stream().mapToInt(List::size).sum()
              + RaidMessages.msg("textos.reservas_recuperaveis", new Object[0])
              + this.state.deliveries.size()
              + RaidMessages.msg("textos.reservas_antigas_incertas", new Object[0])
              + this.state.uncertain.size());
    }
    Runtime runtime = Runtime.getRuntime();
    this.reply(
        source,
        String.format(
            Locale.ROOT,
            "MSPT médio: %.2f; heap usado/máximo: %d/%d MiB. Capacidade depende de ensaio real.",
            (double) this.server.getAverageTickTimeNanos() / 1000000.0,
            (runtime.totalMemory() - runtime.freeMemory()) / 0x100000L,
            runtime.maxMemory() / 0x100000L));
    return 1;
  }

  private int listReservations(CommandSourceStack source) {
    if (!this.healthy) {
      return this.reply(
          source,
          RaidMessages.msg(
              "textos.conferencia_indisponivel_corrija_a_persistencia_primeiro", new Object[0]));
    }
    this.reply(
        source,
        RaidMessages.msg("textos.reservas_antigas_incertas_2", new Object[0])
            + this.state.uncertain.size()
            + RaidMessages.msg(
                "textos.so_devolver_apos_comprovar_que_os_itens_nao_foram_recebidos",
                new Object[0]));
    this.state.uncertain.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .limit(20L)
        .forEach(
            entry ->
                this.reply(
                    source,
                    (String) entry.getKey()
                        + " — "
                        + ((RaidState.Pending) entry.getValue()).count
                        + "x "
                        + ((RaidState.Pending) entry.getValue()).item
                        + RaidMessages.msg("textos.raid", new Object[0])
                        + ((RaidState.Pending) entry.getValue()).raid));
    return 1;
  }

  private int reconcile(
      CommandSourceStack source, String id, LegacyReservationReview.Action action, String reason) {
    if (!this.healthy) {
      return this.reply(
          source,
          RaidMessages.msg(
              "textos.conferencia_indisponivel_corrija_a_persistencia_primeiro", new Object[0]));
    }
    try {
      String actor = source.isPlayer() ? source.getPlayer().getUUID().toString() : "console";
      LegacyReservationReview.resolve(
          this.state, id, action, actor, reason, System.currentTimeMillis());
      this.save();
      LOG.warn(
          "Reserva antiga conferida: id={}, ação={}, operador={}, motivo={}",
          new Object[] {id, action, actor, reason});
      return this.reply(
          source,
          action == LegacyReservationReview.Action.CONFIRM
              ? RaidMessages.msg(
                  "textos.recebimento_confirmado_e_auditado_nenhum_item_adicional_entregue",
                  new Object[0])
              : RaidMessages.msg(
                  "textos.itens_voltaram_as_pendencias_uma_unica_vez_conferencia_auditada",
                  new Object[0]));
    } catch (Exception error) {
      source.sendFailure(
          RaidMessages.chat(
              RaidMessages.msg("textos.conferencia_nao_concluida", new Object[0])
                  + error.getMessage()));
      return 0;
    }
  }

  private int start(CommandSourceStack source, String id) {
    try {
      this.begin(id);
      return this.reply(source, RaidMessages.msg("textos.raid_iniciada", new Object[0]));
    } catch (Exception e) {
      LOG.error("Falha ao iniciar raid", e);
      return this.reply(source, RaidMessages.msg("raid.erro_inicio", "erro", e.getMessage()));
    }
  }

  private int specialStatus(CommandSourceStack source) {
    if (this.state == null) {
      return this.reply(source, "Contador de raids indisponível.");
    }
    if (source.getPlayer() == null) {
      for (String line : this.specialProgress().lines()) {
        this.reply(source, line);
      }
    } else {
      ShirokaiRaids.openSpecialMenu(source.getPlayer());
    }
    return 1;
  }

  static void openSpecialMenu(ServerPlayer player) {
    ShirokaiRaids mod = instance;
    if (mod == null || mod.state == null) {
      return;
    }
    RaidSpecialMenu.open(player, mod::specialProgress, () -> mod.healthy);
  }

  private void beginAutomatic() {
    if (RaidEvents.overrideAutomatic(this)) {
      return;
    }
    if (!this.catalogSettings.enabled) {
      this.begin(RaidBossCatalog.randomId(this.bosses, this.random));
      return;
    }
    RaidAutomaticCatalog.Draw draw =
        RaidAutomaticCatalog.draw(
            RaidCatalogPokemon.species(this.catalogSettings),
            this.catalogSettings,
            this.state.automaticRaidStarts,
            this.state.catalogRecentNormal,
            this.state.catalogRecentSpecial,
            this.random);
    this.begin(draw.boss(), draw);
  }

  private void begin(String id) {
    RaidConfig.Boss definition = this.bosses.get(id);
    if (definition == null) {
      throw new IllegalArgumentException(
          RaidMessages.msg("textos.boss_desconhecido", new Object[0]));
    }
    this.begin(definition, null);
  }

  /*
   * WARNING - void declaration
   */
  private void begin(RaidConfig.Boss boss, RaidAutomaticCatalog.Draw draw) {
    RaidConfig.Boss definition = RaidEvents.decorate(this, boss);
    if (!this.healthy || this.active != null || this.victory != null) {
      throw new IllegalStateException(
          RaidMessages.msg(
              "textos.raids_indisponiveis_ou_ja_existe_uma_raid_ativa", new Object[0]));
    }
    if (this.captures != null && this.captures.anyActive()) {
      throw new IllegalStateException(RaidMessages.msg("captura.aguarde_fases", new Object[0]));
    }
    if (!this.config.spawnConfigured) {
      throw new IllegalStateException(
          RaidMessages.msg("textos.use_raidadmin_setspawn_primeiro", new Object[0]));
    }
    this.validateRewardItems(Map.of(definition.rewards, this.rewards.get(definition.rewards)));
    ServerLevel world =
        this.server.getLevel(
            ResourceKey.create(
                Registries.DIMENSION, ResourceLocation.parse(this.config.dimension)));
    if (world == null) {
      throw new IllegalArgumentException(
          RaidMessages.msg("textos.dimensao_inexistente", new Object[0]));
    }
    if (this.config.y < (double) world.getMinBuildHeight()
        || this.config.y >= (double) world.getMaxBuildHeight()) {
      throw new IllegalArgumentException(
          RaidMessages.msg("textos.altura_de_arena_invalida", new Object[0]));
    }
    long rewardPendingAtStart =
        this.state.modularRewards.grants.values().stream()
            .filter(
                g ->
                    g.status != RaidRewardJournal.Status.DONE
                        && g.status != RaidRewardJournal.Status.SKIPPED)
            .count();
    if (!RaidRewardJournal.hasCapacity(
        rewardPendingAtStart, this.config.maxConcurrentPlayers, this.rewardSettings.integrations)) {
      throw new IllegalStateException(
          "Limite de pendências: resolva as entregas antes de iniciar outra raid.");
    }
    BlockPos center = BlockPos.containing(this.config.x, this.config.y, this.config.z);
    if (!world.getWorldBorder().isWithinBounds(center)) {
      throw new IllegalArgumentException(
          RaidMessages.msg("textos.arena_fora_da_borda_do_mundo", new Object[0]));
    }
    RaidChunkLease lease = new RaidChunkLease(world, new ChunkPos(center), this.config.arenaRadius);
    boolean retained = false;
    try {

      world.getChunkAt(center);
      PokemonProperties properties =
          PokemonProperties.Companion.parse(
              definition.species
                  + " level="
                  + definition.level
                  + " shiny="
                  + definition.shiny
                  + " uncatchable=yes"
                  + (String) (definition.form.isEmpty() ? "" : " form=" + definition.form));
      PokemonEntity entity = properties.createEntity(world);
      if (!entity
          .getPokemon()
          .getSpecies()
          .getResourceIdentifier()
          .equals(
              ResourceLocation.parse(
                  (String)
                      (definition.species.contains(":")
                          ? definition.species
                          : "cobblemon:" + definition.species)))) {
        throw new IllegalArgumentException(
            RaidMessages.msg("textos.especie_invalida_ou_indisponivel", new Object[0]));
      }
      RaidCatalogPokemon.train(entity.getPokemon(), definition);
      entity.getPokemon().setScaleModifier(definition.scale);
      entity.setCustomName(RaidMessages.component(definition.name));
      entity.setPersistenceRequired();
      entity.setInvulnerable(true);
      entity.getEntityData().set(PokemonEntity.getUNBATTLEABLE(), false);
      entity.setNoAi(true);
      entity.addTag("shirokai_raids_boss");
      entity.addTag("shirokai_raid_boss");
      entity.moveTo(
          this.config.x,
          this.config.y,
          this.config.z,
          this.config.spawnYaw,
          this.config.spawnPitch);
      Active candidate =
          new Active(
              definition,
              entity,
              world,
              new Vec3(this.config.x, this.config.y, this.config.z),
              System.currentTimeMillis() + (long) this.config.durationSeconds * 1000L,
              this.config.maxConcurrentPlayers);
      candidate.rewardPendingAtStart = rewardPendingAtStart;
      candidate.rewardSettings = JsonFiles.copy(this.rewardSettings, RaidRewardSettings.class);
      candidate.legacyRewards =
          JsonFiles.copy(this.rewards.get(definition.rewards), RaidConfig.Rewards.class);
      candidate.chunks = lease;
      candidate.battles =
          new TraditionalRaidBattles(
              entity,
              candidate.health,
              definition.damageMultiplier,
              hit -> {
                candidate.damage.record(
                    hit.player(),
                    hit.name(),
                    hit.pokemon(),
                    hit.applied(),
                    System.currentTimeMillis());
                this.announceDamage(candidate, (TraditionalRaidBattles.Hit) hit);
              },
              player ->
                  this.inArena((ServerPlayer) player)
                      && this.joinedCurrentRaid((ServerPlayer) player));
      // An individual defeat ends only the battle, not the player's arena visit.
      // Return recovery is reserved for disconnects, explicit exits and raid completion.
      this.active = candidate;
      RaidPresentation.glow(entity, false);
      if (!world.addFreshEntity(entity)) {
        RaidPresentation.clearGlow(entity);
        this.active = null;
        throw new IllegalStateException(RaidMessages.msg("textos.spawn_recusado", new Object[0]));
      }
      this.state.activeRaid = candidate.id;
      this.state.bossEntity = entity.getUUID().toString();
      this.state.hp = definition.hp;
      this.state.damage.clear();
      this.state.archive.current =
          new RaidArchive.Event(
              candidate.id,
              definition.name,
              definition.species,
              System.currentTimeMillis(),
              definition.hp);
      if (draw != null) {
        RaidAutomaticCatalog.record(this.state, draw, this.catalogSettings);
      }
      try {
        RaidEvents.consumeActive(this);
        this.save();
      } catch (RuntimeException e) {
        RaidPresentation.clearGlow(entity);
        entity.discard();
        this.active = null;
        throw e;
      }
      retained = true;
      this.countdownBar.removeAllPlayers();
      this.broadcast(RaidMessages.msg("raid.spawn", "boss", definition.name));
    } catch (RuntimeException error) {
      if (this.active != null && this.active.chunks == lease) {
        this.cleanup(this.active);
      }
      throw error;
    } finally {
      if (!retained) {
        lease.close();
      }
    }
  }

  private void announceDamage(Active raid, TraditionalRaidBattles.Hit hit) {
    if (hit.applied() <= 0L) {
      return;
    }
    Runnable notify =
        () -> {
          MutableComponent message =
              Component.literal(
                      hit.name()
                          + " causou "
                          + NumberFormat.getIntegerInstance(Locale.forLanguageTag("pt-BR"))
                              .format(hit.applied())
                          + " de dano ao boss.")
                  .withStyle(ChatFormatting.GRAY);
          for (ServerPlayer player : this.server.getPlayerList().getPlayers()) {
            RaidState.ReturnPosition origin = this.state.returns.get(player.getUUID().toString());
            if (origin == null
                || !raid.id.equals(origin.raid)
                || this.reconnecting.contains(player.getUUID())
                || !player.isAlive()
                || player.isSpectator()
                || player.serverLevel() != raid.world
                || !(player.position().distanceToSqr(raid.center)
                    <= this.config.arenaRadius * this.config.arenaRadius)) continue;
            player.sendSystemMessage(message);
          }
        };
    if (this.server.isSameThread()) {
      notify.run();
    } else {
      this.server.execute(notify);
    }
  }

  private boolean joinedCurrentRaid(ServerPlayer player) {
    RaidState.ReturnPosition origin = this.state.returns.get(player.getUUID().toString());
    return this.active != null
        && origin != null
        && this.active.id.equals(origin.raid)
        && !this.reconnecting.contains(player.getUUID());
  }

  private boolean inArena(ServerPlayer player) {
    return this.active != null
        && player.isAlive()
        && !player.isSpectator()
        && player.serverLevel() == this.active.world
        && player.position().distanceToSqr(this.active.center)
            <= this.config.arenaRadius * this.config.arenaRadius;
  }

  public static boolean participating(ServerPlayer player) {
    return instance != null
        && ShirokaiRaids.instance.state != null
        && ShirokaiRaids.instance.state.returns.containsKey(player.getUUID().toString());
  }

  static void inventoryRestored(ServerPlayer player) {
    if (instance != null && ShirokaiRaids.instance.healthy && !RaidInventory.locked(player)) {
      ShirokaiRaids.instance.rewardQueue.add(player.getUUID());
      if (ShirokaiRaids.instance.modularRewards != null) {
        ShirokaiRaids.instance.modularRewards.wake(player.getUUID());
      }
    }
  }

  public static boolean isCaptureActor(BattleActor actor) {
    return instance != null
        && ShirokaiRaids.instance.captures != null
        && actor.getPokemonList().stream()
            .anyMatch(
                p ->
                    ShirokaiRaids.instance.captures.capturePokemon(
                        p.getEffectedPokemon().getUuid()));
  }

  static RaidCapture captureManager() {
    return instance == null ? null : ShirokaiRaids.instance.captures;
  }

  static void throwCaptureBall(ServerPlayer player, InteractionHand hand) {
    ShirokaiRaids mod = instance;
    if (mod == null || !mod.healthy || mod.captures == null) {
      return;
    }
    try {
      mod.captures.throwBall(player, hand);
    } catch (Exception error) {
      LOG.error("Tentativa de captura suspensa", error);
    }
  }

  public static boolean readOnlyRaidMenu(ServerPlayer player) {
    return player.containerMenu instanceof RaidOverviewMenu
        || player.containerMenu instanceof RaidMenu
        || player.containerMenu instanceof PendingRewardMenu;
  }

  private int join(CommandSourceStack source) {
    return this.teleportToArena(source);
  }

  private int leave(CommandSourceStack source) {
    if (!source.isPlayer()) {
      return this.reply(
          source, RaidMessages.msg("textos.comando_disponivel_para_jogadores", new Object[0]));
    }
    if (!this.healthy) {
      return this.reply(
          source,
          RaidMessages.msg("textos.saida_indisponivel_confira_a_persistencia", new Object[0]));
    }
    ServerPlayer player = source.getPlayer();
    String key = player.getUUID().toString();
    RaidState.ReturnPosition origin = this.state.returns.get(key);
    if (origin == null) {
      if (RaidLegacyInventory.pending(player) && RaidAuthentication.ready(player)) {
        try {
          RaidLegacyInventory.recover(player);
        } catch (IOException error) {
          return this.reply(source, error.getMessage());
        }
      }
      return this.reply(
          source,
          RaidMessages.msg("textos.voce_nao_entrou_na_raid_use_raid_entrar", new Object[0]));
    }
    this.reconnecting.add(player.getUUID());
    if (this.attemptReturn(player)) {
      return 1;
    }
    return this.reply(source, pendingReturnMessage(this.returnAttempts.get(player.getUUID())));
  }

  private boolean returnDue(ServerPlayer player) {
    RaidState.ReturnPosition origin = this.state.returns.get(player.getUUID().toString());
    if (origin == null) return false;
    boolean grant =
        this.state.captures.values().stream()
            .anyMatch(
                g ->
                    g.player.equals(player.getUUID().toString())
                        && !g.resolved
                        && g.remaining > 0
                        && System.currentTimeMillis() < g.expiresAt);
    return RaidReturnPolicy.due(
        true,
        this.reconnecting.contains(player.getUUID()),
        this.active != null && this.active.id.equals(origin.raid)
            && this.inReturnArena(player, player.serverLevel(), player.position()),
        this.victory != null && this.victory.raid.equals(origin.raid),
        this.captures != null && this.captures.active(player.getUUID()),
        grant);
  }

  public static boolean returnPending(UUID id) {
    ShirokaiRaids mod = instance;
    if (mod == null || mod.server == null || !mod.server.isSameThread() || mod.state == null) {
      return false;
    }
    ServerPlayer player = mod.server.getPlayerList().getPlayer(id);
    return player != null && mod.returnDue(player);
  }

  public static String recoverReturn(UUID id, boolean login) {
    ShirokaiRaids mod = instance;
    if (mod == null || mod.server == null || !mod.server.isSameThread() || mod.state == null) {
      return "NONE";
    }
    return ShirokaiRaids.recoverReturn(mod.server.getPlayerList().getPlayer(id), login);
  }

  public static String recoverReturn(ServerPlayer player, boolean login) {
    ShirokaiRaids mod = instance;
    if (mod == null
        || mod.server == null
        || !mod.server.isSameThread()
        || mod.state == null
        || player == null
        || player.getServer() != mod.server
        || !mod.state.returns.containsKey(player.getUUID().toString())) {
      return "NONE";
    }
    if (login) {
      mod.reconnecting.add(player.getUUID());
    }
    if (!mod.returnDue(player)) {
      return "NONE";
    }
    return mod.attemptReturn(player) ? "RECOVERED" : "PENDING";
  }

  public static boolean recoveryAuthentication(UUID id, String command) {
    ShirokaiRaids mod = instance;
    if (mod == null || mod.server == null || !mod.server.isSameThread()) {
      return false;
    }
    ServerPlayer player = mod.server.getPlayerList().getPlayer(id);
    if (player == null) {
      return false;
    }
    return ShirokaiRaids.returnPending(id)
        && RaidAuthentication.command(
            mod.server.getCommands().getDispatcher(), command, mod.config.recoveryAuthCommands);
  }

  private static final String WAITING_FOR_AUTH = "aguardando autenticação";

  private boolean returnFailure(
      ServerPlayer player, ReturnAttempt attempt, String reason, Exception error) {
    boolean notify = this.tick - attempt.notice >= 1200L;
    if (notify || !reason.equals(attempt.reason)) {
      if (error == null) {
        LOG.warn("Retorno de raid pendente para {}: {}", player.getUUID(), reason);
      } else {
        LOG.warn("Retorno de raid pendente para {}: {}", player.getUUID(), reason, error);
      }
    }
    attempt.reason = reason;
    if (notify) {
      attempt.notice = this.tick;
      player.sendSystemMessage(RaidMessages.chat(pendingReturnMessage(attempt)));
    }
    return false;
  }

  private static String pendingReturnMessage(ReturnAttempt attempt) {
    String reason = attempt == null ? "" : attempt.reason;
    if (reason.equals(WAITING_FOR_AUTH)) {
      return "Retorno pendente: aguardando autenticação. Faça login para continuar.";
    }
    return "Retorno pendente: "
        + (reason.isBlank() ? "aguardando próxima tentativa" : reason)
        + ". A recuperação será tentada novamente. Você pode acompanhar pelo menu /raid.";
  }

  private boolean attemptReturn(ServerPlayer player) {
    if (this.stopping) return false;
    UUID id = player.getUUID();
    String key = id.toString();
    RaidState.ReturnPosition origin = this.state.returns.get(key);
    if (origin == null) return true;
    ReturnAttempt attempt = this.returnAttempts.computeIfAbsent(id, ignored -> new ReturnAttempt());
    if (this.tick < attempt.next
        && (!WAITING_FOR_AUTH.equals(attempt.reason) || !RaidAuthentication.ready(player))) {
      return false;
    }
    attempt.next = this.tick + (long) this.config.recoveryRetrySeconds * 20L;
    if (!this.healthy) {
      return this.returnFailure(player, attempt, "persistência indisponível", null);
    }
    if (!RaidAuthentication.ready(player)) {
      return this.returnFailure(player, attempt, WAITING_FOR_AUTH, null);
    }
    if (!player.isAlive() || player.isPassenger()) {
      return this.returnFailure(player, attempt, "aguardando jogador vivo e fora de veículo", null);
    }

    String stage = "falha ao recuperar inventário legado";
    try {
      RaidLegacyInventory.recover(player);
      stage = "falha ao encerrar a sessão de raid";
      if (this.victory != null) this.victory.animation.removeViewer(player);
      if (this.active != null) {
        this.active.battles.leave(id);
        this.active.bar.removePlayer(player);
      }
      if (this.captures != null) this.captures.close(player, true);
      if (BattleRegistry.getBattleByParticipatingPlayer(player) != null) {
        return this.returnFailure(player, attempt, "outra batalha ainda está ativa", null);
      }
      player.closeContainer();

      stage = "falha ao confirmar o teleporte de retorno";
      if (attempt.arrived == null || !attempt.arrived.matches(player)
          || this.returnDestinationProblem(player, attempt.arrived) != null) {
        attempt.arrived = null;
        attempt.fallback = false;
        String problem = this.moveForReturn(player, origin, attempt);
        if (problem != null) return this.returnFailure(player, attempt, problem, null);
      }
      player.fallDistance = 0.0f;

      stage = "falha ao restaurar inventário da raid";
      RaidInventory.removeRaidBalls(player);
      RaidSessionInventory.restore(player);
      stage = "falha ao confirmar a posição de retorno no arquivo do jogador";
      RaidReturnPersistence.saveAndVerify(this.server, player);

      stage = "falha ao salvar o registro de retorno da raid";
      RaidState.ArenaExit exit = this.state.arenaExits.remove(key);
      this.state.returns.remove(key);
      try {
        this.save();
      } catch (RuntimeException error) {
        this.state.returns.put(key, origin);
        if (exit != null) this.state.arenaExits.put(key, exit);
        throw error;
      }
    } catch (Exception error) {
      return this.returnFailure(player, attempt, stage + "; dados preservados", error);
    }

    this.reconnecting.remove(id);
    this.returnAttempts.remove(id);
    try {
      RaidSessionInventory.flush(player);
    } catch (IOException | RuntimeException error) {
      LOG.warn("Itens extras da raid preservados para {} após o retorno", id, error);
    }
    ShirokaiRaids.inventoryRestored(player);
    if (attempt.fallback) {
      player.sendSystemMessage(RaidMessages.chat("O local anterior estava indisponível. "
          + "Seu retorno foi concluído em um local seguro."));
    } else {
      player.sendSystemMessage(RaidMessages.chat(RaidMessages.msg("raid.retorno", new Object[0])));
    }
    return true;
  }

  private String moveForReturn(
      ServerPlayer player, RaidState.ReturnPosition origin, ReturnAttempt attempt) {
    String problem = "destino salvo inválido";
    ReturnLocation saved = this.returnLocation(origin);
    if (saved != null) {
      problem = this.returnDestinationProblem(player, saved);
      if (problem == null) {
        if (this.goToReturnLocation(player, saved)) {
          attempt.arrived = saved;
          return null;
        }
        problem = "teleporte recusado ou destino não confirmado";
      }
      ReturnLocation nearby = this.returnNearby(player, saved, false);
      if (nearby != null) {
        attempt.arrived = nearby;
        attempt.fallback = true;
        return null;
      }
    } else if (origin.dimension != null && ResourceLocation.tryParse(origin.dimension) != null
        && this.server.getLevel(ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.parse(origin.dimension))) == null) {
      problem = "dimensão de origem indisponível";
    }

    // A player already relocated outside the arena can finish restoring their items where they are.
    ReturnLocation here = new ReturnLocation(player.serverLevel(), player.position(),
        player.getYRot(), player.getXRot());
    if (this.config.spawnConfigured && !this.inReturnArena(player, here.world, here.point)
        && this.returnDestinationProblem(player, here) == null) {
      attempt.arrived = here;
      attempt.fallback = true;
      return null;
    }

    var tried = new HashSet<ReturnLocation>();
    if (saved != null) tried.add(saved);
    for (RaidState.ReturnPosition spawn : RaidReturnFallback.spawns(player)) {
      ReturnLocation target = this.returnLocation(spawn);
      if (target == null || !tried.add(target)) continue;
      ReturnLocation arrival = this.returnDestinationProblem(player, target) == null
              && !this.inReturnArena(player, target.world, target.point)
              && this.goToReturnLocation(player, target)
          ? target : this.returnNearby(player, target, true);
      if (arrival != null) {
        attempt.arrived = arrival;
        attempt.fallback = true;
        return null;
      }
    }
    return problem;
  }

  private ReturnLocation returnLocation(RaidState.ReturnPosition position) {
    if (position.dimension == null
        || !Double.isFinite(position.x + position.y + position.z)
        || Math.abs(position.x) > 2.9999984E7
        || Math.abs(position.z) > 2.9999984E7
        || !Float.isFinite(position.yaw)
        || !Float.isFinite(position.pitch)) return null;
    ResourceLocation dimension = ResourceLocation.tryParse(position.dimension);
    if (dimension == null) return null;
    ServerLevel world = this.server.getLevel(ResourceKey.create(Registries.DIMENSION, dimension));
    return world == null ? null : new ReturnLocation(world,
        new Vec3(position.x, position.y, position.z), position.yaw, position.pitch);
  }

  private String returnDestinationProblem(ServerPlayer player, ReturnLocation location) {
    ServerLevel world = location.world;
    Vec3 point = location.point;
    BlockPos feet = BlockPos.containing(point);
    if (point.y <= world.getMinBuildHeight()
        || point.y + player.getBbHeight() >= world.getMaxBuildHeight()
        || !world.getWorldBorder().isWithinBounds(feet)) {
      return "destino salvo inválido";
    }
    world.getChunkAt(feet);
    if (!this.safeBodyAt(world, player, point, null, true)) {
      return "destino salvo sem piso seguro ou obstruído";
    }
    if (!GuardRaidAccess.canReturn(player, world, point.x, point.y, point.z)) {
      return "entrada ou teleporte de retorno recusado pelo Guard";
    }
    return null;
  }

  private ReturnLocation returnNearby(ServerPlayer player, ReturnLocation target, boolean spawn) {
    int refused = 0;
    for (Vec3 point : RaidReturnFallback.nearby(target.point)) {
      var candidate = new ReturnLocation(target.world, point, target.yaw, target.pitch);
      if ((spawn && this.inReturnArena(player, candidate.world, point))
          || this.returnDestinationProblem(player, candidate) != null) continue;
      if (this.goToReturnLocation(player, candidate)) return candidate;
      if (++refused >= 8) break;
    }
    return null;
  }

  private boolean inReturnArena(ServerPlayer player, ServerLevel world, Vec3 point) {
    String dimension = world.dimension().location().toString();
    RaidState.ArenaExit exit = this.state.arenaExits.get(player.getUUID().toString());
    return (this.config.spawnConfigured
            && this.config.dimension.equals(dimension)
            && nearRaidColumn(point, this.config.x, this.config.z, this.config.arenaRadius))
        || (this.config.entry.configured
            && this.config.entry.dimension.equals(dimension)
            && nearRaidColumn(point, this.config.entry.x, this.config.entry.z, this.config.arenaRadius))
        || (exit != null && exit.dimension.equals(dimension)
            && nearRaidColumn(point, exit.x, exit.z, exit.radius));
  }

  private static boolean nearRaidColumn(Vec3 point, double x, double z, double radius) {
    double dx = point.x - x;
    double dz = point.z - z;
    return dx * dx + dz * dz <= radius * radius;
  }

  private boolean goToReturnLocation(ServerPlayer player, ReturnLocation arrival) {
    if (arrival.matches(player)) return true;
    GuardRaidAccess.invalidate(player.getUUID());
    return player.teleportTo(arrival.world, arrival.point.x, arrival.point.y, arrival.point.z,
            Set.of(), arrival.yaw, arrival.pitch)
        && arrival.matches(player);
  }

  private int damage(CommandSourceStack source) {
    try {
      ServerPlayer p = source.getPlayerOrException();
      return this.reply(
          source,
          (String)
              (this.active == null
                  ? RaidMessages.msg("textos.nenhuma_raid_ativa", new Object[0])
                  : RaidMessages.msg("textos.dano_aplicado", new Object[0])
                      + this.active.damage.damage(p.getUUID())
                      + String.format(
                          Locale.ROOT,
                          " (%.2f%%)",
                          100.0
                              * this.active.damage.contribution(
                                  p.getUUID(), this.active.health.maximum()))));
    } catch (Exception e) {
      return this.reply(
          source, RaidMessages.msg("textos.comando_disponivel_para_jogadores", new Object[0]));
    }
  }

  private int ranking(CommandSourceStack source) {
    if (this.active == null) {
      return this.reply(source, RaidMessages.msg("textos.nenhuma_raid_ativa", new Object[0]));
    }
    this.active.damage.ranking().stream()
        .limit(10L)
        .forEach(e -> this.reply(source, e.name() + ": " + e.damage() + " HP"));
    return 1;
  }

  private void updateCountdown(long now) {
    if (!this.healthy
        || this.active != null
        || this.victory != null
        || this.captures != null && this.captures.anyActive()
        || !this.config.spawnConfigured
        || !this.config.automaticRaids) {
      this.countdownBar.removeAllPlayers();
      return;
    }
    long remaining = Math.max(0L, this.state.nextRaid - now);
    this.countdownBar.setName(
        RaidEventPresentation.title(
            RaidMessages.component(
                RaidMessages.msg(
                    "bossbar.proxima", "tempo", RaidTime.format((remaining + 999L) / 1000L))),
            this));
    this.countdownBar.setProgress(
        RaidSchedule.countdownProgress(remaining, this.config.intervalSeconds));
    for (ServerPlayer player : this.server.getPlayerList().getPlayers()) {
      this.countdownBar.addPlayer(player);
    }
  }

  private void tick() {
    block21:
    {
      ++this.tick;
      if (this.server == null) {
        return;
      }
      if (!this.healthy) {
        this.cancelVictory();
        this.countdownBar.removeAllPlayers();
        if (this.captures != null) {
          this.captures.shutdown();
        }
        return;
      }
      try {
        if (this.captures != null) {
          this.captures.tick();
        }
        this.advanceVictory();
        this.retryRewards();
        if (this.tick % 20L == 0L && this.modularRewards != null) {
          this.modularRewards.tick(this.rewardSettings.integrations.deliveriesPerTick);
        }
        if (this.active != null) {
          this.active.battles.tick();
          if (this.active.health.current() == 0L) {
            this.finish(
                true,
                RaidMessages.msg(
                    "textos.boss_derrotado_recompensas_disponiveis_em_raid_recompensas",
                    new Object[0]));
            return;
          }
          if (this.tick % 10L == 0L) {
            boolean lowHealthFlash =
                this.active.health.fraction() <= 0.2 && this.tick / 10L % 2L == 0L;
            this.active.bar.setColor(
                lowHealthFlash ? BossEvent.BossBarColor.RED : BossEvent.BossBarColor.RED);
          }
        }
        if (this.tick % 20L != 0L) {
          return;
        }
        long now = System.currentTimeMillis();
        this.returnExpiredPlayers(now);
        this.updateCountdown(now);
        if (this.active != null) {
          if (now >= this.active.ends) {
            this.finish(
                RaidArchive.Outcome.TIMEOUT,
                RaidMessages.msg("textos.raid_encerrada_por_tempo", new Object[0]));
            return;
          }
          if (this.active.boss.isRemoved()
              || !this.active.boss.isAlive()
              || this.active.boss.level() != this.active.world
              || this.server.getLevel(this.active.world.dimension()) != this.active.world) {
            this.finish(
                false,
                RaidMessages.msg(
                    "textos.boss_removido_ou_deslocado_raid_cancelada_com_seguranca",
                    new Object[0]));
            return;
          }
          if (this.active.boss.position().distanceToSqr(this.active.center)
              > this.config.arenaRadius * this.config.arenaRadius) {
            this.active.boss.teleportTo(
                this.active.center.x, this.active.center.y, this.active.center.z);
          }
          this.active.bar.setProgress((float) this.active.health.fraction());
          this.active.bar.setName(
              RaidEventPresentation.title(
                  RaidMessages.component(
                      RaidMessages.msg(
                          "bossbar.titulo",
                          "boss",
                          this.active.definition.name,
                          "vida",
                          this.active.health.current(),
                          "vida_maxima",
                          this.active.health.maximum(),
                          "tempo",
                          RaidTime.format(Math.max(0L, (this.active.ends - now) / 1000L)))),
                  this));
          for (ServerPlayer player : this.server.getPlayerList().getPlayers()) {
            if (this.inArena(player) && this.joinedCurrentRaid(player)) {
              this.active.bar.addPlayer(player);
              continue;
            }
            this.active.bar.removePlayer(player);
            this.active.battles.leave(player.getUUID());
          }
          if (this.tick % 200L == 0L) {
            this.snapshot();
          }
          break block21;
        }
        if (this.victory != null
            || !this.config.spawnConfigured
            || !this.config.automaticRaids
            || this.captures != null && this.captures.anyActive()) break block21;
        if (RaidSchedule.due(now, this.state.nextRaid, false)) {
          try {
            this.beginAutomatic();
          } catch (Exception e) {
            LOG.warn("Raid automática adiada", e);
            this.state.nextRaid = RaidSchedule.next(now, this.config.intervalSeconds);
            this.save();
          }
        }
        this.updateCountdown(now);
      } catch (Exception e) {
        LOG.error("Raid suspensa após falha; verifique o estado persistente", e);
        this.healthy = false;
        this.countdownBar.removeAllPlayers();
        this.cancelVictory();
        if (this.active == null) break block21;
        this.cleanup(this.active);
      }
    }
  }

  private void snapshot() {
    this.capture(this.active);
    this.save();
  }

  private void capture(Active raid) {
    this.state.hp = raid.health.current();
    this.state.damage.clear();
    this.state.archive.current.damage.clear();
    for (RaidDamageTracker.Entry e : raid.damage.ranking()) {
      String key = e.player().toString();
      this.state.damage.put(key, e.damage());
      this.state.archive.current.damage.put(key, e.damage());
      this.state.archive.current.participants.put(key, e.name());
    }
  }

  private void finish(boolean defeated, String message) {
    this.finish(defeated ? RaidArchive.Outcome.VICTORY : RaidArchive.Outcome.CANCELLED, message);
  }

  /*
   * WARNING - Removed try catching itself - possible behaviour change.
   */
  private void finish(RaidArchive.Outcome outcome, String message) {
    if (this.active == null) {
      if (outcome != RaidArchive.Outcome.VICTORY) {
        this.cancelVictory();
        if (this.captures != null) {
          this.captures.shutdown();
        }
        this.returnExpiredPlayers(System.currentTimeMillis());
        if (!message.isBlank()) {
          this.broadcast(message);
        }
      }
      return;
    }
    Active raid = this.active;
    boolean deferred = false;
    boolean defeated = outcome == RaidArchive.Outcome.VICTORY;
    long victoryTime = System.currentTimeMillis();
    HashSet<UUID> present = new HashSet<UUID>();
    if (defeated) {
      for (ServerPlayer player : this.server.getPlayerList().getPlayers()) {
        if (!this.inArena(player) || !this.joinedCurrentRaid(player)) continue;
        present.add(player.getUUID());
      }
    }
    try {
      this.capture(raid);
      HashMap<String, Map<String, Integer>> drops = new HashMap<String, Map<String, Integer>>();
      if (defeated && !this.state.completed.contains(raid.id)) {
        this.modularRewards.award(
            raid.id,
            raid.definition.id,
            raid.definition.difficulty,
            raid.health.maximum(),
            raid.damage.ranking(),
            raid.rewardSettings,
            this.random);
        RaidConfig.Rewards table = raid.legacyRewards;
        for (RaidDamageTracker.Entry entry : raid.damage.ranking()) {
          double contribution;
          if (!raid.rewardSettings.integrations.legacyItems
              || (contribution = raid.damage.contribution(entry.player(), raid.health.maximum()))
                  < table.minimumContribution) continue;
          for (RaidLootRoller.Drop drop :
              HeldItemPolicy.legacy(
                  RaidLootRoller.roll(table, contribution, this.random), this, entry)) {
            this.state
                .pending
                .computeIfAbsent(entry.player().toString(), k -> new ArrayList())
                .add(new RaidState.Pending(raid.id, drop.item(), drop.count()));
            drops
                .computeIfAbsent(entry.player().toString(), key -> new TreeMap<String, Integer>())
                .merge(drop.item(), drop.count(), Integer::sum);
          }
        }
        if (this.captures != null) {
          this.captures.award(
              raid.id, raid.definition, this.config, raid.damage.ranking(), present, victoryTime);
        }
        for (Map.Entry entry : this.state.returns.entrySet()) {
          if (!raid.id.equals(((RaidState.ReturnPosition) entry.getValue()).raid)) continue;
          RaidState.ArenaExit exit = new RaidState.ArenaExit();
          exit.deadline = victoryTime + 600000L;
          exit.dimension = raid.world.dimension().location().toString();
          exit.x = raid.center.x;
          exit.y = raid.center.y;
          exit.z = raid.center.z;
          exit.radius = this.config.arenaRadius;
          this.state.arenaExits.put((String) entry.getKey(), exit);
        }
        this.state.completed.add(raid.id);
      }
      this.state.archive.complete(outcome, System.currentTimeMillis(), drops);
      this.state.nextRaid = RaidSchedule.next(victoryTime, this.config.intervalSeconds);
      this.state.activeRaid = null;
      this.state.bossEntity = null;
      RaidEvents.finished(this, outcome);
      this.save();
      if (defeated) {
        raid.battles.close();
        RaidVictoryTransition animation =
            new RaidVictoryTransition(raid.boss, raid.chunks, raid.bar);
        this.victory = new Victory(raid.id, Set.copyOf(present), animation);
        this.active = null;
        deferred = true;
        animation.begin(
            raid.definition.name,
            this.server.getPlayerList().getPlayers().stream()
                .filter(p -> present.contains(p.getUUID()))
                .toList());
      }
    } finally {
      if (!deferred) {
        this.cleanup(raid);
      }
    }
    if (!defeated) {
      this.returnExpiredPlayers(System.currentTimeMillis());
      if (!message.isBlank()) {
        this.broadcast(message);
      }
    }
    if (defeated) {
      for (RaidDamageTracker.Entry entry : raid.damage.ranking()) {
        this.rewardQueue.add(entry.player());
      }
    }
  }

  /*
   * WARNING - Removed try catching itself - possible behaviour change.
   */
  private void advanceVictory() {
    Victory current = this.victory;
    if (current == null || !current.animation.tick()) {
      return;
    }
    this.victory = null;
    try {
      for (ServerPlayer player : this.server.getPlayerList().getPlayers()) {
        if (!current.present.contains(player.getUUID())
            || this.captures == null
            || !this.captures.hasGrant(player)) continue;
        RaidState.ReturnPosition origin = this.state.returns.get(player.getUUID().toString());
        if (origin == null || !current.raid.equals(origin.raid)) {
          this.captures.close(player, true);
          continue;
        }
        try {
          this.captures.start(player);
        } catch (Exception error) {
          this.captures.close(player, RaidCapture.Outcome.CANCELLED);
          LOG.warn("Captura não iniciada após transição", error);
        }
      }
    } finally {
      current.animation.close();
    }
  }

  private void cancelVictory() {
    Victory current = this.victory;
    if (current == null) {
      return;
    }
    this.victory = null;
    try {
      current.animation.close();
    } finally {
      boolean removed = this.state.captures.values().removeIf(g -> current.raid.equals(g.raid));
      if (removed && this.healthy) {
        this.save();
      }
    }
  }

  private void returnExpiredPlayers(long now) {
    if (this.stopping) {
      return;
    }
    for (ServerPlayer player : List.copyOf(this.server.getPlayerList().getPlayers())) {
      if (!this.returnDue(player)) continue;
      this.attemptReturn(player);
    }
  }

  private int openRaidMenu(CommandSourceStack source, boolean global) {
    if (!this.healthy) {
      return this.reply(
          source,
          RaidMessages.msg("textos.historico_indisponivel_confira_a_persistencia", new Object[0]));
    }
    try {
      ServerPlayer player = source.getPlayerOrException();
      if (!RaidMenu.allowed(player, global)) {
        return this.reply(
            source,
            RaidMessages.msg("textos.voce_nao_tem_permissao_para_abrir_este_menu", new Object[0]));
      }
      RaidMenu.open(
          player,
          this.state,
          ZoneId.of(this.config.menuTimeZone),
          global,
          RaidArchive.Metric.PARTICIPATIONS,
          0,
          () -> this.healthy);
      return 1;
    } catch (Exception error) {
      return this.reply(
          source,
          RaidMessages.msg("textos.menu_disponivel_para_jogadores_com_permissao", new Object[0]));
    }
  }

  private int pendingMenu(CommandSourceStack source) {
    try {
      ShirokaiRaids.openPendingMenu(source.getPlayerOrException());
      return 1;
    } catch (Exception error) {
      return this.reply(
          source,
          RaidMessages.msg(
              "textos.menu_disponivel_para_jogadores_com_persistencia_e_permissao_disponiveis",
              new Object[0]));
    }
  }

  static void openPendingMenu(ServerPlayer player) {
    ShirokaiRaids mod = instance;
    if (mod == null || !mod.healthy || !PendingRewardMenu.allowed(player)) {
      player.sendSystemMessage(
          RaidMessages.chat(
              RaidMessages.msg(
                  "textos.menu_de_recompensas_indisponivel_neste_momento", new Object[0])));
      return;
    }
    PendingRewardMenu.open(
        player,
        mod.state,
        ZoneId.of(mod.config.menuTimeZone),
        0,
        () -> mod.healthy,
        () -> mod.claim(player.createCommandSourceStack()));
  }

  static String rewardName(String type, String reference) {
    return reference.equals("impactor:dollars")
        ? "Dollars"
        : (reference.equals("impactor:tokens")
            ? "Tokens"
            : (type.equals("fragment") ? "Fragmentos de chave (" + reference + ")" : reference));
  }

  private int adminRewardMenu(CommandSourceStack source, String boss) {
    try {
      if (!this.healthy) {
        return this.reply(source, "Prévia indisponível: confira a persistência do servidor.");
      }
      ServerPlayer player = source.getPlayerOrException();
      RaidAdminRewardMenu.open(player, this::adminRewardSource, () -> this.healthy, boss);
      return 1;
    } catch (Exception error) {
      return this.reply(source, "Não foi possível abrir a prévia: " + error.getMessage());
    }
  }

  private RaidAdminRewardMenu.Source adminRewardSource() {
    ArrayList<RaidAdminRewardMenu.Context> contexts = new ArrayList<RaidAdminRewardMenu.Context>();
    contexts.add(
        new RaidAdminRewardMenu.Context("", "Padrão da dificuldade", null, null, null, null, ""));
    if (this.active != null) {
      contexts.add(
          new RaidAdminRewardMenu.Context(
              "@active",
              "Raid em andamento: " + this.active.definition.name,
              this.active.definition.difficulty,
              this.active.definition.rewards,
              this.active.rewardSettings,
              this.active.legacyRewards,
              this.active.definition.id));
    }
    this.bosses.values().stream()
        .sorted(Comparator.comparing(b -> b.id))
        .forEach(
            b ->
                contexts.add(
                    new RaidAdminRewardMenu.Context(
                        b.id, b.name, b.difficulty, b.rewards, null, null, b.id)));
    HashMap<String, RaidAutomaticCatalog.Species> auto = new HashMap<>();
    if (this.rewardSettings.bosses.values.keySet().stream()
        .anyMatch(id -> id.startsWith("auto_"))) {
      for (RaidAutomaticCatalog.Species species :
          RaidCatalogPokemon.species(this.catalogSettings)) {
        auto.put(
            "auto_"
                + species
                    .id()
                    .substring(species.id().indexOf(58) + 1)
                    .replaceAll("[^a-z0-9_-]", "_"),
            species);
      }
    }
    for (String id2 : new TreeSet<String>(this.rewardSettings.bosses.values.keySet())) {
      if (this.bosses.containsKey(id2)) continue;
      RaidAutomaticCatalog.Species species = (RaidAutomaticCatalog.Species) auto.get(id2);
      String difficulty2 = species == null ? null : RaidAutomaticCatalog.difficulty(species);
      String legacyTable =
          difficulty2 == null
              ? null
              : this.catalogSettings.profiles.get((Object) difficulty2).rewards;
      contexts.add(
          new RaidAdminRewardMenu.Context(
              id2,
              species == null ? "Override: " + id2 : species.name() + " (override)",
              difficulty2,
              legacyTable,
              null,
              null,
              id2));
    }
    HashMap tables = new HashMap();
    this.catalogSettings.profiles.forEach(
        (difficulty, profile) -> tables.put(difficulty, profile.rewards));
    Map handlers = this.modularRewards == null ? Map.of() : this.modularRewards.handlers();
    return new RaidAdminRewardMenu.Source(
        this.rewardSettings,
        Map.copyOf(this.rewards),
        Map.copyOf(tables),
        List.copyOf(contexts),
        (type, reference) -> {
          if (type.equals("item")) {
            ResourceLocation key = ResourceLocation.tryParse(reference);
            return key != null && BuiltInRegistries.ITEM.containsKey(key);
          }
          RaidRewardHandler handler = (RaidRewardHandler) handlers.get(type);
          return handler != null && handler.available((String) reference);
        });
  }

  private int rewardReload(CommandSourceStack source) {
    try {
      RaidRewardSettings next;
      this.rewardSettings = next = RaidRewardSettings.load(this.configDir.resolve("rewards-v2"));
      return this.reply(
          source, "Tabelas de recompensas recarregadas. Raids iniciadas preservam suas tabelas.");
    } catch (Exception error) {
      return this.reply(
          source, "Recarregamento recusado; tabelas anteriores preservadas: " + error.getMessage());
    }
  }

  private int rewardStatus(CommandSourceStack source) {
    if (this.state == null) {
      return this.reply(source, "Recompensas indisponíveis.");
    }
    for (RaidRewardJournal.Status status : RaidRewardJournal.Status.values()) {
      this.reply(
          source,
          "Recompensas "
              + String.valueOf((Object) status)
              + ": "
              + this.state.modularRewards.grants.values().stream()
                  .filter(g -> g.status == status)
                  .count());
    }
    this.state.modularRewards.grants.values().stream()
        .filter(g -> g.status == RaidRewardJournal.Status.PENDING)
        .collect(
            Collectors.groupingBy(
                g -> g.choice.reward.type + "/" + g.choice.reward.reference, Collectors.counting()))
        .forEach((type, count) -> this.reply(source, "Pendentes " + type + ": " + count));
    this.state.modularRewards.grants.values().stream()
        .filter(g -> g.status == RaidRewardJournal.Status.UNCERTAIN)
        .limit(20L)
        .forEach(
            g ->
                this.reply(
                    source,
                    g.id
                        + " | "
                        + g.player
                        + " | "
                        + g.choice.reward.reference
                        + " x"
                        + String.valueOf(g.choice.amount)));
    return 1;
  }

  private int rewardReview(CommandSourceStack source, String id, boolean paid, String reason) {
    try {
      if (!this.healthy || this.modularRewards == null) {
        throw new IllegalStateException("Persistência indisponível");
      }
      this.modularRewards.review(id, paid, source.getTextName() + ": " + reason);
      return this.reply(source, "Conferência registrada.");
    } catch (Exception error) {
      return this.reply(source, "Conferência recusada: " + error.getMessage());
    }
  }

  int deliverRewards(ServerPlayer player) {
    if (RaidInventory.locked(player)) {
      return 0;
    }
    try {
      return this.rewardDelivery.deliver(new PlayerRewardTarget(this.server, player), 4);
    } catch (Exception error) {
      this.healthy = false;
      LOG.error(
          "Entregas suspensas: reserva preservada. Confira os armazenamentos antes de reiniciar.",
          error);
      if (this.active != null) {
        this.cleanup(this.active);
      }
      throw new IllegalStateException(
          RaidMessages.msg("textos.persistencia_de_recompensas_precisa_de_atencao", new Object[0]),
          error);
    }
  }

  static {
    LOG = LoggerFactory.getLogger("shirokai_raids");
  }

  private RaidSpecialMenu.Progress specialProgress() {
    return new RaidSpecialMenu.Progress(
        this.state.automaticRaidStarts,
        this.catalogSettings.enabled,
        this.config.automaticRaids,
        this.catalogSettings.selectionMode,
        this.catalogSettings.difficultyWeights);
  }

  private int catalogStatus(CommandSourceStack source) {
    if (this.state == null) {
      return this.reply(source, "Catálogo indisponível.");
    }
    List<RaidAutomaticCatalog.Species> species = RaidCatalogPokemon.species(this.catalogSettings);
    TreeMap<String, Long> counts = new TreeMap<>();
    species.stream()
        .filter(p -> RaidAutomaticCatalog.eligible(p, this.catalogSettings))
        .forEach(p -> counts.merge(RaidAutomaticCatalog.difficulty(p), 1L, Long::sum));
    this.reply(
        source,
        "Catálogo: "
            + String.valueOf(counts)
            + " | raids automáticas iniciadas: "
            + this.state.automaticRaidStarts
            + (this.catalogSettings.weighted()
                ? " | chances: "
                    + String.valueOf(this.catalogSettings.difficultyWeights)
                    + " (sem espécies elegíveis, redistribuídas entre disponíveis)."
                : " | próxima especial em "
                    + RaidAutomaticCatalog.slotsUntilSpecial(this.state.automaticRaidStarts)
                    + " raid(s)."));
    return 1;
  }

  private int recoverInventory(CommandSourceStack source, String name) {
    ServerPlayer player = this.server.getPlayerList().getPlayerByName(name);
    if (player == null) return this.reply(source, "Jogador precisa estar online.");
    if (ShirokaiRaids.participating(player))
      return this.reply(source, "Jogador ainda participa da raid; conclua o retorno primeiro.");
    if (this.state.returns.containsKey(player.getUUID().toString()) && !this.attemptReturn(player))
      return this.reply(source, "Retorno pendente; inventário preservado. Consulte o log.");
    try {
      RaidLegacyInventory.recover(player);
      RaidSessionInventory.flush(player);
      if (RaidSessionInventory.data(player) != null || RaidLegacyInventory.pending(player))
        return this.reply(source, "Ainda há itens pendentes. Libere espaço e tente novamente.");
      return this.reply(source, "Inventário confirmado; jogador pode entrar na próxima raid.");
    } catch (Exception error) {
      LOG.warn("Recuperação manual do inventário pendente para {}", player.getUUID(), error);
      this.recordInventoryProblem(player, error);
      return this.reply(source, "Recuperação pendente: " + error.getMessage()
          + " Diagnóstico em config/shirokai-raids/inventory-recovery/.");
    }
  }

  private void recordInventoryProblem(ServerPlayer player, Exception error) {
    try {
      Path directory = this.configDir.resolve("inventory-recovery");
      Files.createDirectories(directory);
      String reason = String.valueOf(error.getMessage()).replace('\n', ' ').replace('\r', ' ');
      String line = java.time.Instant.now() + " jogador=" + player.getUUID()
          + " tipo=" + error.getClass().getSimpleName() + " motivo=" + reason
          + " marcador=" + (RaidSessionInventory.data(player) == null ? "ausente" : "pendente")
          + " retorno=" + this.state.returns.containsKey(player.getUUID().toString()) + "\n";
      Files.writeString(directory.resolve(player.getUUID() + ".log"), line,
          java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
    } catch (IOException loggingError) {
      LOG.warn("Não foi possível gravar diagnóstico do inventário de {}", player.getUUID(), loggingError);
    }
  }

  private void retryRewards() {
    if (this.tick % 20L == 0L) {
      for (ServerPlayer player : this.server.getPlayerList().getPlayers()) {
        if (RaidSessionInventory.data(player) == null || ShirokaiRaids.participating(player))
          continue;
        try {
          RaidSessionInventory.flush(player);
        } catch (Exception error) {
          LOG.debug("Inventário guardado aguarda recuperação", error);
        }
      }
    }
    RaidRewardDispatch.deliverQueued(this.rewardQueue, this, this.server);
    if (this.tick % 100L == 0L) {
      RaidRewardDispatch.maintain(this.state, this.server);
      for (ServerPlayer player : this.server.getPlayerList().getPlayers()) {
        String id = player.getUUID().toString();
        if (!RaidInventory.locked(player)
            && (!this.state.pending.getOrDefault(id, List.of()).isEmpty()
                || this.state.deliveries.values().stream().anyMatch(d -> d.player.equals(id)))) {
          this.rewardQueue.add(player.getUUID());
        }
      }
    }
  }

  private int claim(CommandSourceStack source) {
    if (!this.healthy) {
      return this.reply(
          source,
          RaidMessages.msg(
              "textos.resgate_indisponivel_persistencia_precisa_de_atencao", new Object[0]));
    }
    try {
      ServerPlayer player = source.getPlayerOrException();
      String key = player.getUUID().toString();
      if (this.tick < this.claimCooldown.getOrDefault(player.getUUID(), 0L)) {
        return this.reply(
            source,
            RaidMessages.msg("textos.aguarde_cinco_segundos_entre_resgates", new Object[0]));
      }
      this.claimCooldown.put(player.getUUID(), this.tick + 100L);
      int delivered = this.deliverRewards(player);
      return this.reply(
          source, RaidRewardDispatch.request(this.modularRewards, this.state, player, delivered));
    } catch (Exception e) {
      LOG.error("Falha no resgate; reserva preservada", e);
      return this.reply(source, RaidMessages.msg("recompensas.erro", new Object[0]));
    }
  }

  private static final class Active {
    final String id = UUID.randomUUID().toString();
    final RaidConfig.Boss definition;
    final PokemonEntity boss;
    final ServerLevel world;
    final Vec3 center;
    final RaidCombatCoordinator health;
    long rewardPendingAtStart;
    final Set<UUID> rewardParticipants = new HashSet<UUID>();
    RaidRewardSettings rewardSettings;
    RaidConfig.Rewards legacyRewards;
    RaidChunkLease chunks;
    TraditionalRaidBattles battles;
    final RaidDamageTracker damage = new RaidDamageTracker();
    final long ends;
    final ServerBossEvent bar;

    Active(
        RaidConfig.Boss definition,
        PokemonEntity boss,
        ServerLevel world,
        Vec3 center,
        long ends,
        int capacity) {
      this.definition = definition;
      this.boss = boss;
      this.world = world;
      this.center = center;
      this.ends = ends;
      this.health = new RaidCombatCoordinator(UUID.fromString(this.id), definition.hp, capacity);
      this.bar =
          new ServerBossEvent(
              RaidMessages.component(definition.name),
              BossEvent.BossBarColor.RED,
              BossEvent.BossBarOverlay.PROGRESS);
    }
  }

  private record Victory(String raid, Set<UUID> present, RaidVictoryTransition animation) {}

  private record ReturnLocation(ServerLevel world, Vec3 point, float yaw, float pitch) {
    boolean matches(ServerPlayer player) {
      return player.serverLevel() == world && player.position().distanceToSqr(point) <= 1.0E-8;
    }
  }

  private static final class ReturnAttempt {
    ReturnLocation arrived;
    boolean fallback;
    long next;
    long notice = -4611686018427387904L;
    String reason = "";

    private ReturnAttempt() {}
  }
}
