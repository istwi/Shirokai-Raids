package com.shirokai.raids;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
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

final class PendingRewardMenu extends ChestMenu {
  private final ServerPlayer viewer;
  private final RaidState state;
  private final ZoneId zone;
  private final int page;
  private final int pages;
  private final BooleanSupplier available;
  private final Runnable attempt;
  private final List<Entry> entries;

  static boolean allowed(ServerPlayer player) {
    CommandSourceStack source = player.createCommandSourceStack();
    return RaidPermissions.check(source, "shirokai.raids.use", true)
        && RaidPermissions.check(source, "shirokai.raids.rewards", true);
  }

  static void open(
      ServerPlayer player,
      RaidState state,
      ZoneId zone,
      int requestedPage,
      BooleanSupplier available,
      Runnable attempt) {
    if (!available.getAsBoolean() || !PendingRewardMenu.allowed(player)) {
      return;
    }
    ArrayList entries = new ArrayList();
    String owner = player.getUUID().toString();
    state
        .pending
        .getOrDefault(owner, List.of())
        .forEach(p -> entries.add(new Entry((RaidState.Pending) p, null)));
    state.deliveries.values().stream()
        .filter(d -> d.player.equals(owner))
        .forEach(d -> entries.add(new Entry(d.reward, null)));
    state.modularRewards.grants.values().stream()
        .filter(
            g ->
                g.player.equals(owner)
                    && g.status != RaidRewardJournal.Status.DONE
                    && g.status != RaidRewardJournal.Status.SKIPPED)
        .forEach(g -> entries.add(new Entry(null, (RaidRewardJournal.Grant) g)));
    int pages = Math.max(1, (entries.size() + 17) / 18);
    int page = Math.max(0, Math.min(pages - 1, requestedPage));
    player.openMenu(
        new SimpleMenuProvider(
            (id, inventory, p) ->
                new PendingRewardMenu(
                    id, player, state, zone, page, pages, available, attempt, entries),
            Component.literal("Recompensas pendentes · " + (page + 1) + "/" + pages)));
  }

  private PendingRewardMenu(
      int id,
      ServerPlayer player,
      RaidState state,
      ZoneId zone,
      int page,
      int pages,
      BooleanSupplier available,
      Runnable attempt,
      List<Entry> entries) {
    super(MenuType.GENERIC_9x3, id, player.getInventory(), new SimpleContainer(27), 3);
    this.viewer = player;
    this.state = state;
    this.zone = zone;
    this.page = page;
    this.pages = pages;
    this.available = available;
    this.attempt = attempt;
    this.entries = List.copyOf(entries);
    for (int i = 0; i < 18 && page * 18 + i < entries.size(); ++i) {
      ItemStack stack;
      Entry entry = entries.get(page * 18 + i);
      ArrayList<Component> lore = new ArrayList<Component>();
      if (entry.modular != null) {
        RaidRewardJournal.Grant grant = entry.modular;
        String reference = grant.choice.reward.reference;
        String type = grant.choice.reward.type;
        stack = new ItemStack(PendingRewardMenu.item(type, reference));
        String label =
            type.equals("item")
                ? stack.getHoverName().getString()
                : ShirokaiRaids.rewardName(type, reference);
        stack.set(
            DataComponents.CUSTOM_NAME,
            Component.literal(label + " ×" + grant.choice.amount.toPlainString()));
        lore.add(
            Component.literal("Categoria: " + (grant.scope.equals("special") ? "TOP 3" : "Geral")));
        lore.add(
            Component.literal(
                "Estado: "
                    + (switch (grant.status) {
                      case RaidRewardJournal.Status.PENDING -> "Pendente";
                      case RaidRewardJournal.Status.IN_FLIGHT -> "Em processamento";
                      case RaidRewardJournal.Status.UNCERTAIN -> "Em conferência";
                      default -> grant.status.toString();
                    })));
        lore.add(Component.literal(RaidRewardDispatch.reason(state, player, grant)));
        lore.add(Component.literal("Prêmio: " + reference));
        lore.add(Component.literal("Raid: " + grant.raid));
        lore.add(Component.literal("Transação: " + grant.id));
      } else {
        RaidState.Pending reward = entry.legacy;
        stack = new ItemStack(PendingRewardMenu.item("item", reward.item));
        lore.add(Component.literal("Quantidade pendente: " + reward.count));
        lore.add(Component.literal("Raid: " + reward.raid));
        lore.add(
            Component.literal(
                RaidInventory.locked(player)
                    ? "Finalize a captura e saia da raid"
                    : "Entrega sujeita a espaço e confirmação do recibo"));
        lore.add(Component.literal("Prêmio: " + reward.item));
      }
      lore.add(Component.literal("Clique no prêmio para resgatar, ou use o botão de resgate."));
      stack.set(DataComponents.LORE, new ItemLore(lore));
      this.getContainer().setItem(i, stack);
    }
    if (entries.isEmpty()) {
      this.getContainer()
          .setItem(4, PendingRewardMenu.icon(Items.PAPER, "Nenhuma recompensa pendente"));
    }
    if (page > 0) {
      this.getContainer()
          .setItem(
              18,
              PendingRewardMenu.icon(
                  Items.ARROW, RaidMessages.msg("textos.pagina_anterior", new Object[0])));
    }
    this.getContainer()
        .setItem(
            19,
            PendingRewardMenu.icon(
                Items.BOOK, RaidMessages.msg("textos.historico_pessoal", new Object[0])));
    this.getContainer()
        .setItem(
            20,
            PendingRewardMenu.icon(
                Items.GOLD_INGOT, RaidMessages.msg("textos.ranking_global", new Object[0])));
    this.getContainer()
        .setItem(21, PendingRewardMenu.icon(Items.EMERALD, "Pendências: " + entries.size()));
    boolean claimable =
        entries.stream()
            .anyMatch(
                e -> e.legacy != null || e.modular.status == RaidRewardJournal.Status.PENDING);
    this.getContainer()
        .setItem(
            22,
            PendingRewardMenu.icon(
                !claimable || RaidInventory.locked(player) ? Items.GRAY_DYE : Items.LIME_DYE,
                RaidInventory.locked(player)
                    ? "Saia da raid antes de receber itens"
                    : (claimable
                        ? "Resgatar recompensas disponíveis"
                        : (entries.isEmpty()
                            ? "Nenhuma recompensa para resgatar"
                            : "Pendências em conferência; contate a administração"))));
    this.getContainer()
        .setItem(
            23, PendingRewardMenu.icon(Items.CLOCK, "Atualizar lista e situação das entregas"));
    this.getContainer()
        .setItem(
            24,
            PendingRewardMenu.icon(
                Items.PAPER, "Sem espaço: preservado. Em conferência: contate a administração."));
    this.getContainer()
        .setItem(
            25,
            PendingRewardMenu.icon(
                Items.BARRIER, RaidMessages.msg("textos.fechar", new Object[0])));
    if (page + 1 < pages) {
      this.getContainer()
          .setItem(
              26,
              PendingRewardMenu.icon(
                  Items.ARROW, RaidMessages.msg("textos.proxima_pagina", new Object[0])));
    }
  }

  void refreshReceipt() {
    if (this.viewer.containerMenu == this) {
      PendingRewardMenu.open(
          this.viewer, this.state, this.zone, this.page, this.available, this.attempt);
    }
  }

  private static Item item(String type, String reference) {
    if (type.equals("item")) {
      Item item;
      ResourceLocation key = ResourceLocation.tryParse(reference);
      if (key != null
          && BuiltInRegistries.ITEM.containsKey(key)
          && (item = BuiltInRegistries.ITEM.get(key)) != Items.AIR) {
        return item;
      }
      return Items.BARRIER;
    }
    return switch (type) {
      case "currency" -> {
        if (reference.equals("impactor:tokens")) {
          yield Items.AMETHYST_SHARD;
        }
        yield Items.GOLD_INGOT;
      }
      case "fragment" -> Items.PRISMARINE_SHARD;
      case "title" -> Items.NAME_TAG;
      case "particle" -> Items.FIREWORK_STAR;
      default -> Items.CHEST;
    };
  }

  private static ItemStack icon(Item item, String name) {
    ItemStack stack = new ItemStack(item);
    stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
    return stack;
  }

  @Override
  public boolean stillValid(Player player) {
    return player == this.viewer
        && this.available.getAsBoolean()
        && PendingRewardMenu.allowed(this.viewer);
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
    if (player != this.viewer || this.viewer.containerMenu != this) {
      return;
    }
    if (!this.stillValid(player)) {
      this.viewer.closeContainer();
      return;
    }
    if (type == ClickType.PICKUP && button == 0) {
      if (slot >= 0 && slot < 18 && this.page * 18 + slot < this.entries.size()) {
        Entry entry = this.entries.get(this.page * 18 + slot);
        if (entry.modular != null) {
          RaidRewardDispatch.requestOne(this.state, this.viewer, entry.modular.id);
          PendingRewardMenu.open(
              this.viewer, this.state, this.zone, this.page, this.available, this.attempt);
          return;
        }
      }
      if (slot == 25) {
        this.viewer.closeContainer();
        return;
      }
      if (slot == 19 || slot == 20) {
        RaidMenu.open(
            this.viewer,
            this.state,
            this.zone,
            slot == 20,
            RaidArchive.Metric.PARTICIPATIONS,
            0,
            this.available);
        return;
      }
      if (slot == 22) {
        this.attempt.run();
        if (!this.available.getAsBoolean()) {
          this.viewer.closeContainer();
          return;
        }
      }
      if (slot == 22
          || slot == 23
          || slot == 18 && this.page > 0
          || slot == 26 && this.page + 1 < this.pages) {
        PendingRewardMenu.open(
            this.viewer,
            this.state,
            this.zone,
            slot == 18 ? this.page - 1 : (slot == 26 ? this.page + 1 : this.page),
            this.available,
            this.attempt);
      }
    }
    this.broadcastFullState();
  }

  private record Entry(RaidState.Pending legacy, RaidRewardJournal.Grant modular) {}
}
