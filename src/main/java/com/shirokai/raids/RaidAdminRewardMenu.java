package com.shirokai.raids;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

final class RaidAdminRewardMenu extends ChestMenu {
  static final List<String> DIFFICULTIES =
      List.of("normal", "raro", "epico", "lendario", "supremo");
  static final List<Integer> RANKS =
      List.of(
          Integer.valueOf(1),
          Integer.valueOf(2),
          Integer.valueOf(3),
          Integer.valueOf(4),
          Integer.valueOf(5),
          Integer.valueOf(10),
          Integer.valueOf(25),
          Integer.valueOf(50),
          Integer.valueOf(100));
  private final ServerPlayer viewer;
  private final Supplier<Source> source;
  private final BooleanSupplier healthy;
  private final View view;
  private final int pages;
  private final List<Context> contexts;

  static boolean allowed(ServerPlayer player) {
    CommandSourceStack command = player.createCommandSourceStack();
    return RaidPermissions.check(command, "shirokai.raids.admin", command.hasPermission(2));
  }

  static boolean allowedCommand(String command) {
    return command
        .strip()
        .matches("raidadmin(?: +menu| +especial| +recompensas(?: +[a-z0-9_@.-]+)?)?");
  }

  static void open(
      ServerPlayer player, Supplier<Source> source, BooleanSupplier healthy, String requested) {
    if (!healthy.getAsBoolean() || !RaidAdminRewardMenu.allowed(player)) {
      return;
    }
    Source data = source.get();
    String boss =
        requested == null
            ? (data.contexts.stream().anyMatch(c -> c.id.equals("@active")) ? "@active" : "")
            : requested;
    if (!boss.isEmpty() && data.contexts.stream().noneMatch(c -> c.id.equals(boss))) {
      throw new IllegalArgumentException("Boss/override não encontrado: " + boss);
    }
    RaidAdminRewardMenu.open(
        player,
        source,
        healthy,
        new View("normal", RaidRewardOdds.Scope.GENERAL, 1, 0.1, boss, 0, false),
        data);
  }

  private static void open(
      ServerPlayer player,
      Supplier<Source> source,
      BooleanSupplier healthy,
      View view,
      Source data) {
    if (!healthy.getAsBoolean() || !RaidAdminRewardMenu.allowed(player)) {
      return;
    }
    player.openMenu(
        new SimpleMenuProvider(
            (id, inventory, p) -> new RaidAdminRewardMenu(id, player, source, healthy, view, data),
            RaidMessages.component(RaidMessages.msg("admin.recompensas.titulo", new Object[0]))));
  }

  private RaidAdminRewardMenu(
      int id,
      ServerPlayer player,
      Supplier<Source> source,
      BooleanSupplier healthy,
      View requested,
      Source data) {
    super(MenuType.GENERIC_9x6, id, player.getInventory(), new SimpleContainer(54), 6);
    this.viewer = player;
    this.source = source;
    this.healthy = healthy;
    this.contexts = data.contexts;
    if (requested.bosses) {
      this.pages = Math.max(1, (this.contexts.size() + 44) / 45);
      int page = Math.clamp((long) requested.page, 0, this.pages - 1);
      this.view =
          new View(
              requested.difficulty,
              requested.scope,
              requested.rank,
              requested.share,
              requested.boss,
              page,
              true);
      for (int i = 0; i < 45 && page * 45 + i < this.contexts.size(); ++i) {
        Context c2 = this.contexts.get(page * 45 + i);
        this.getContainer()
            .setItem(
                i,
                RaidAdminRewardMenu.icon(
                    c2.id.equals("@active") ? Items.NETHER_STAR : Items.PAPER,
                    "&e" + c2.label,
                    List.of(
                        "&7" + (c2.id.isEmpty() ? "Perfil padrão" : c2.id),
                        c2.snapshot != null
                            ? "&bTabelas preservadas da raid ativa"
                            : "&7Configuração atual; próximas raids",
                        "&fClique para consultar.")));
      }
      if (page > 0) {
        this.getContainer()
            .setItem(45, RaidAdminRewardMenu.icon(Items.ARROW, "&eAnterior", List.of()));
      }
      this.getContainer()
          .setItem(
              49,
              RaidAdminRewardMenu.icon(
                  Items.BOOK, "&fVoltar", List.of("&7Página " + (page + 1) + "/" + this.pages)));
      this.getContainer()
          .setItem(50, RaidAdminRewardMenu.icon(Items.BARRIER, "&cFechar", List.of()));
      if (page + 1 < this.pages) {
        this.getContainer()
            .setItem(53, RaidAdminRewardMenu.icon(Items.ARROW, "&ePróxima", List.of()));
      }
      return;
    }
    Context context =
        this.contexts.stream()
            .filter(c -> c.id.equals(requested.boss))
            .findFirst()
            .orElse(this.contexts.getFirst());
    String base = context.difficulty == null ? requested.difficulty : context.difficulty;
    RaidRewardSettings settings = context.snapshot == null ? data.settings : context.snapshot;
    String legacyId =
        context.legacyTable == null ? data.defaultTables.get(base) : context.legacyTable;
    RaidConfig.Rewards legacy =
        context.legacySnapshot == null ? data.legacy.get(legacyId) : context.legacySnapshot;
    RaidRewardOdds.Result odds =
        RaidRewardOdds.calculate(
            settings,
            base,
            context.rewardBossId,
            requested.scope,
            requested.rank,
            requested.share,
            legacy);
    this.pages = Math.max(1, (odds.lines().size() + 26) / 27);
    int page = Math.clamp((long) requested.page, 0, this.pages - 1);
    this.view =
        new View(
            odds.difficulty(),
            requested.scope,
            requested.rank,
            requested.share,
            context.id,
            page,
            false);
    for (int i = 0; i < 5; ++i) {
      this.getContainer()
          .setItem(
              i,
              RaidAdminRewardMenu.icon(
                  RaidAdminRewardMenu.difficultyItem(i),
                  (odds.difficulty().equals(DIFFICULTIES.get(i)) ? "&f» " : "")
                      + RaidAdminRewardMenu.difficultyName(DIFFICULTIES.get(i)),
                  List.of("&7Consultar perfil padrão", "&7Selecionar limpa o filtro de boss.")));
    }
    this.getContainer()
        .setItem(
            5,
            RaidAdminRewardMenu.icon(
                Items.CHEST,
                "&eCategoria: " + RaidAdminRewardMenu.scopeName(this.view.scope),
                List.of("&7Clique: Gerais → TOP 3 → Itens antigos")));
    this.getContainer()
        .setItem(
            6,
            RaidAdminRewardMenu.icon(
                Items.GOLDEN_HELMET,
                "&ePosição: " + this.view.rank + "º",
                List.of(
                    "&7Clique para mudar a posição.",
                    "&fTOP 1: " + RaidRewardOdds.percent(odds.topChances().get(0)),
                    "&fTOP 2: " + RaidRewardOdds.percent(odds.topChances().get(1)),
                    "&fTOP 3: " + RaidRewardOdds.percent(odds.topChances().get(2)),
                    "&7Fora do TOP 3: sem sorteio especial.")));
    this.getContainer()
        .setItem(
            7,
            RaidAdminRewardMenu.icon(
                Items.IRON_SWORD,
                "&eContribuição: " + RaidRewardOdds.percent(this.view.share),
                List.of(
                    "&7Clique para alterar a simulação.",
                    "&7As chances respeitam contribuição e posição.")));
    this.getContainer()
        .setItem(
            8,
            RaidAdminRewardMenu.icon(
                Items.NAME_TAG,
                "&eBoss: " + context.label,
                List.of(
                    "&7Clique para escolher boss/override.",
                    context.snapshot == null
                        ? "&7Configuração atual"
                        : "&bSnapshot da raid em andamento")));
    ArrayList<String> typeLore = new ArrayList<String>();
    typeLore.add(
        this.view.scope == RaidRewardOdds.Scope.GENERAL
            ? "&7Ao menos um por tipo, por vitória"
            : (this.view.scope == RaidRewardOdds.Scope.LEGACY
                ? "&7Chance por sorteio, não por vitória"
                : "&7Por vitória e posição simulada"));
    odds.types()
        .forEach(
            (key, chance) ->
                typeLore.add(
                    "&f" + RaidRewardOdds.typeName(key) + ": &e" + RaidRewardOdds.percent(chance)));
    this.getContainer()
        .setItem(9, RaidAdminRewardMenu.icon(Items.GOLD_INGOT, "&6&lChances por tipo", typeLore));
    ArrayList<String> rarityLore = new ArrayList<String>();
    rarityLore.add(
        this.view.scope == RaidRewardOdds.Scope.GENERAL
            ? "&7Ao menos um por raridade, por vitória"
            : (this.view.scope == RaidRewardOdds.Scope.LEGACY
                ? "&7Chance por sorteio, não por vitória"
                : "&7Por vitória e posição simulada"));
    odds.rarities()
        .forEach(
            (key, chance) ->
                rarityLore.add(
                    "&f"
                        + RaidRewardOdds.rarityName(key)
                        + ": &e"
                        + RaidRewardOdds.percent(chance)));
    rarityLore.add("&7Raridade do prêmio ≠ dificuldade do boss.");
    this.getContainer()
        .setItem(
            10,
            RaidAdminRewardMenu.icon(Items.AMETHYST_SHARD, "&d&lChances por raridade", rarityLore));
    this.getContainer()
        .setItem(
            11,
            RaidAdminRewardMenu.icon(
                Items.GLASS_BOTTLE,
                "&eSem prêmio: " + RaidRewardOdds.percent(odds.none()),
                List.of(
                    "&7Nesta categoria e situação simulada.",
                    "&7Itens antigos: chance por sorteio.")));
    this.getContainer()
        .setItem(
            12,
            RaidAdminRewardMenu.icon(
                Items.BOOK,
                "&fComo ler as porcentagens",
                List.of(
                    "&7" + odds.basis(),
                    this.view.scope == RaidRewardOdds.Scope.GENERAL
                        ? "&7Cada prêmio geral é um sorteio separado."
                        : "&7As chances incluem o filtro selecionado.",
                    "&7TOP 3: chance da posição × peso × chance.",
                    "&7Duplicatas/compensações ocorrem depois.",
                    "&7Disponibilidade não elimina o sorteio:",
                    "&7prêmios sem integração ficam pendentes.")));
    this.getContainer()
        .setItem(
            13,
            RaidAdminRewardMenu.icon(
                Items.COMPARATOR,
                "&fEstado e multiplicadores",
                List.of(
                    odds.enabled() ? "&aCategoria ativada" : "&cCategoria desativada",
                    "&7Quantidade: multiplicador x" + RaidAdminRewardMenu.number(odds.multiplier()),
                    "&7Contribuição mínima: "
                        + RaidRewardOdds.percent(
                            this.view.scope == RaidRewardOdds.Scope.LEGACY && legacy != null
                                ? legacy.minimumContribution
                                : settings.integrations.minimumContribution),
                    this.view.scope == RaidRewardOdds.Scope.LEGACY
                        ? "&7Máximo de itens por vitória: "
                            + (legacy == null ? 0 : legacy.maximumItems)
                        : "&7Máximo por entrega: " + settings.integrations.maximumAmount,
                    "&7Fragmentos: máximo de 64.",
                    "&7Quantidades mostram a contribuição simulada.")));
    this.getContainer()
        .setItem(
            14,
            RaidAdminRewardMenu.icon(
                Items.NETHER_STAR,
                "&6Próxima raid especial",
                List.of(
                    "&7Clique para consultar o contador.",
                    "&7Veja quantas raids faltam para a especial.")));
    this.getContainer()
        .setItem(
            15,
            RaidAdminRewardMenu.icon(
                Items.NAME_TAG,
                "&fPolíticas de cosméticos",
                List.of(
                    "&7Títulos: " + String.valueOf((Object) settings.duplicates.titles.policy),
                    "&7Partículas: "
                        + String.valueOf((Object) settings.duplicates.particles.policy),
                    "&7Chances mostradas são antes das políticas.")));
    this.getContainer()
        .setItem(
            16,
            RaidAdminRewardMenu.icon(
                Items.CLOCK,
                "&aAtualizar configurações da prévia",
                List.of(
                    "&7Lê as configurações já carregadas.",
                    "&7Para reler JSON: /raidadmin rewardreload")));
    this.getContainer().setItem(17, RaidAdminRewardMenu.icon(Items.BARRIER, "&cFechar", List.of()));
    for (int i = 0; i < 27 && page * 27 + i < odds.lines().size(); ++i) {
      RaidRewardOdds.Line line = odds.lines().get(page * 27 + i);
      boolean available = data.available.test(line.type(), line.reference());
      ArrayList<String> lore = new ArrayList<String>();
      lore.add("&7" + line.id());
      lore.add(
          "&7Tipo: &f"
              + RaidRewardOdds.typeName(RaidRewardOdds.typeKey(line.type(), line.reference())));
      lore.add("&7Raridade: &f" + RaidRewardOdds.rarityName(line.rarity()));
      lore.add(
          (this.view.scope == RaidRewardOdds.Scope.LEGACY
                  ? "&aChance por sorteio: &f"
                  : "&aChance inicial: &f")
              + RaidRewardOdds.percent(line.chance()));
      lore.add("&7Chance configurada: " + RaidRewardOdds.percent(line.configuredChance()));
      if (this.view.scope != RaidRewardOdds.Scope.GENERAL) {
        lore.add("&7Seleção por peso: " + RaidRewardOdds.percent(line.selectionChance()));
      }
      lore.add(
          (this.view.scope == RaidRewardOdds.Scope.LEGACY
                  ? "&7Quantidade base: &f"
                  : "&7Quantidade calculada: &f")
              + line.minimum()
              + "–"
              + line.maximum());
      if (this.view.scope == RaidRewardOdds.Scope.GENERAL && line.type().equals("currency")) {
        lore.add("&7Valor por dano; sem sorteio ou multiplicadores.");
      }
      lore.add("&7Contribuição mínima: " + RaidRewardOdds.percent(line.minimumContribution()));
      lore.add(
          "&7Posição máxima: "
              + String.valueOf(
                  this.view.scope == RaidRewardOdds.Scope.SPECIAL
                      ? Integer.valueOf(
                          Math.min(3, line.maximumRank() == 0 ? 3 : line.maximumRank()))
                      : (line.maximumRank() == 0
                          ? "Sem restrição"
                          : Integer.valueOf(line.maximumRank()))));
      lore.add(line.eligible() ? "&aElegível nesta simulação" : "&cNão elegível nesta simulação");
      lore.add(
          available ? "&aIntegração/item disponível" : "&eIndisponível; entrega ficará pendente");
      lore.add("&8" + line.reference());
      Item item = RaidAdminRewardMenu.itemFor(line.type(), line.reference());
      this.getContainer()
          .setItem(
              18 + i,
              RaidAdminRewardMenu.icon(
                  item, "&f" + ShirokaiRaids.rewardName(line.type(), line.reference()), lore));
    }
    if (odds.lines().isEmpty()) {
      this.getContainer()
          .setItem(
              31,
              RaidAdminRewardMenu.icon(Items.PAPER, "&7Nenhuma recompensa neste pool", List.of()));
    }
    if (page > 0) {
      this.getContainer()
          .setItem(45, RaidAdminRewardMenu.icon(Items.ARROW, "&eAnterior", List.of()));
    }
    this.getContainer()
        .setItem(
            49,
            RaidAdminRewardMenu.icon(
                Items.PAPER,
                "&fPágina " + (page + 1) + "/" + this.pages,
                List.of(
                    "&7" + RaidAdminRewardMenu.scopeName(this.view.scope), "&7" + odds.basis())));
    if (page + 1 < this.pages) {
      this.getContainer()
          .setItem(53, RaidAdminRewardMenu.icon(Items.ARROW, "&ePróxima", List.of()));
    }
  }

  private static String number(double value) {
    return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString().replace('.', ',');
  }

  static String scopeName(RaidRewardOdds.Scope scope) {
    return switch (scope) {
      default -> throw new MatchException(null, null);
      case RaidRewardOdds.Scope.GENERAL -> "Gerais";
      case RaidRewardOdds.Scope.SPECIAL -> "TOP 3";
      case RaidRewardOdds.Scope.LEGACY -> "Itens antigos";
    };
  }

  static String difficultyName(String difficulty) {
    return switch (difficulty) {
      case "normal" -> "&aNormal";
      case "raro" -> "&9Raro";
      case "epico" -> "&5Épico";
      case "lendario" -> "&6Lendário";
      case "supremo" -> "&cSupremo";
      default -> difficulty;
    };
  }

  private static Item difficultyItem(int i) {
    return List.of(
            Items.IRON_INGOT,
            Items.LAPIS_LAZULI,
            Items.AMETHYST_SHARD,
            Items.GOLD_INGOT,
            Items.NETHER_STAR)
        .get(i);
  }

  private static Item itemFor(String type, String reference) {
    if (type.equals("item")) {
      ResourceLocation id = ResourceLocation.tryParse(reference);
      if (id != null && BuiltInRegistries.ITEM.containsKey(id)) {
        return BuiltInRegistries.ITEM.get(id);
      }
      return Items.BARRIER;
    }
    return switch (type) {
      case "currency" -> {
        if (reference.equals("impactor:tokens")) {
          yield Items.AMETHYST_SHARD;
        }
        yield Items.GOLD_NUGGET;
      }
      case "fragment" -> Items.PRISMARINE_SHARD;
      case "title" -> Items.NAME_TAG;
      case "particle" -> Items.FIREWORK_STAR;
      default -> Items.CHEST;
    };
  }

  private static ItemStack icon(Item item, String name, List<String> lore) {
    ItemStack stack = new ItemStack(item);
    stack.set(DataComponents.CUSTOM_NAME, RaidMessages.component(name));
    stack.set(
        DataComponents.LORE, new ItemLore(lore.stream().map(RaidMessages::component).toList()));
    return stack;
  }

  @Override
  public boolean stillValid(Player player) {
    return player == this.viewer
        && this.healthy.getAsBoolean()
        && RaidAdminRewardMenu.allowed(this.viewer);
  }

  @Override
  public ItemStack quickMoveStack(Player player, int slot) {
    return ItemStack.EMPTY;
  }

  @Override
  public boolean canDragTo(Slot slot) {
    return false;
  }

  @Override
  public void clicked(int slot, int button, ClickType type, Player player) {
    if (player != this.viewer) {
      return;
    }
    if (!this.stillValid(player)) {
      this.viewer.closeContainer();
      return;
    }
    if (type != ClickType.PICKUP || button != 0) {
      this.broadcastFullState();
      return;
    }
    if (!this.view.bosses && slot == 17 || this.view.bosses && slot == 50) {
      this.viewer.closeContainer();
      return;
    }
    View next = this.view;
    if (this.view.bosses) {
      if (slot >= 0 && slot < 45 && this.view.page * 45 + slot < this.contexts.size()) {
        Context c = this.contexts.get(this.view.page * 45 + slot);
        next =
            new View(
                this.view.difficulty,
                this.view.scope,
                this.view.rank,
                this.view.share,
                c.id,
                0,
                false);
      } else if (slot == 49) {
        next =
            new View(
                this.view.difficulty,
                this.view.scope,
                this.view.rank,
                this.view.share,
                this.view.boss,
                0,
                false);
      } else if (slot == 45 && this.view.page > 0) {
        next =
            new View(
                this.view.difficulty,
                this.view.scope,
                this.view.rank,
                this.view.share,
                this.view.boss,
                this.view.page - 1,
                true);
      } else if (slot == 53 && this.view.page + 1 < this.pages) {
        next =
            new View(
                this.view.difficulty,
                this.view.scope,
                this.view.rank,
                this.view.share,
                this.view.boss,
                this.view.page + 1,
                true);
      }
    } else if (slot >= 0 && slot < 5) {
      next =
          new View(
              DIFFICULTIES.get(slot),
              this.view.scope,
              this.view.rank,
              this.view.share,
              "",
              0,
              false);
    } else if (slot == 5) {
      next =
          new View(
              this.view.difficulty,
              RaidRewardOdds.Scope.values()[(this.view.scope.ordinal() + 1) % 3],
              this.view.rank,
              this.view.share,
              this.view.boss,
              0,
              false);
    } else if (slot == 6) {
      next =
          new View(
              this.view.difficulty,
              this.view.scope,
              RANKS.get((RANKS.indexOf(this.view.rank) + 1) % RANKS.size()),
              this.view.share,
              this.view.boss,
              0,
              false);
    } else if (slot == 7) {
      TreeSet<Double> shares =
          new TreeSet<Double>(
              List.of(
                  Double.valueOf(0.01),
                  Double.valueOf(0.05),
                  Double.valueOf(0.1),
                  Double.valueOf(0.25),
                  Double.valueOf(0.5),
                  Double.valueOf(0.75),
                  Double.valueOf(1.0)));
      shares.add(this.source.get().settings.integrations.minimumContribution);
      List<Double> values = List.copyOf(shares);
      double share =
          values.stream()
              .filter(s -> s > this.view.share + 1.0E-9)
              .findFirst()
              .orElse(values.getFirst());
      next =
          new View(
              this.view.difficulty,
              this.view.scope,
              this.view.rank,
              share,
              this.view.boss,
              0,
              false);
    } else if (slot == 8) {
      next =
          new View(
              this.view.difficulty,
              this.view.scope,
              this.view.rank,
              this.view.share,
              this.view.boss,
              0,
              true);
    } else {
      if (slot == 14) {
        ShirokaiRaids.openSpecialMenu(this.viewer);
        return;
      }
      if (slot == 16) {
        next =
            new View(
                this.view.difficulty,
                this.view.scope,
                this.view.rank,
                this.view.share,
                this.view.boss,
                this.view.page,
                false);
      } else if (slot == 45 && this.view.page > 0) {
        next =
            new View(
                this.view.difficulty,
                this.view.scope,
                this.view.rank,
                this.view.share,
                this.view.boss,
                this.view.page - 1,
                false);
      } else if (slot == 53 && this.view.page + 1 < this.pages) {
        next =
            new View(
                this.view.difficulty,
                this.view.scope,
                this.view.rank,
                this.view.share,
                this.view.boss,
                this.view.page + 1,
                false);
      }
    }
    if (!next.equals(this.view) || slot == 16 && !this.view.bosses) {
      RaidAdminRewardMenu.open(this.viewer, this.source, this.healthy, next, this.source.get());
      return;
    }
    this.broadcastFullState();
  }

  record Source(
      RaidRewardSettings settings,
      Map<String, RaidConfig.Rewards> legacy,
      Map<String, String> defaultTables,
      List<Context> contexts,
      BiPredicate<String, String> available) {}

  record View(
      String difficulty,
      RaidRewardOdds.Scope scope,
      int rank,
      double share,
      String boss,
      int page,
      boolean bosses) {}

  record Context(
      String id,
      String label,
      String difficulty,
      String legacyTable,
      RaidRewardSettings snapshot,
      RaidConfig.Rewards legacySnapshot,
      String rewardBossId) {}
}
