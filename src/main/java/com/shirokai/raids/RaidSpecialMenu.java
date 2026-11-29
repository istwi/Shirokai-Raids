package com.shirokai.raids;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponents;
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

final class RaidSpecialMenu extends ChestMenu {
  private final ServerPlayer viewer;
  private final Supplier<Progress> progress;
  private final BooleanSupplier available;
  private Progress displayed;

  static void open(ServerPlayer player, Supplier<Progress> progress, BooleanSupplier available) {
    if (!available.getAsBoolean() || !RaidAdminRewardMenu.allowed(player)) {
      return;
    }
    player.openMenu(
        new SimpleMenuProvider(
            (id, inventory, p) -> new RaidSpecialMenu(id, player, progress, available),
            RaidMessages.component("&6Próxima raid especial")));
  }

  private RaidSpecialMenu(
      int id, ServerPlayer viewer, Supplier<Progress> progress, BooleanSupplier available) {
    super(MenuType.GENERIC_9x3, id, viewer.getInventory(), new SimpleContainer(27), 3);
    this.viewer = viewer;
    this.progress = progress;
    this.available = available;
    this.render();
  }

  private void render() {
    this.displayed = this.progress.get();
    this.getContainer()
        .setItem(
            13,
            RaidSpecialMenu.icon(
                Items.NETHER_STAR, "&6Próxima raid especial", this.displayed.lines()));
    this.getContainer()
        .setItem(
            22,
            RaidSpecialMenu.icon(
                Items.CLOCK,
                "&aAtualizar",
                List.of("Atualização automática enquanto o menu está aberto.")));
    this.getContainer().setItem(26, RaidSpecialMenu.icon(Items.BARRIER, "&cFechar", List.of()));
  }

  private static ItemStack icon(Item item, String name, List<String> lore) {
    ItemStack stack = new ItemStack(item);
    stack.set(DataComponents.CUSTOM_NAME, RaidMessages.component(name));
    stack.set(
        DataComponents.LORE, new ItemLore(lore.stream().map(RaidMessages::component).toList()));
    return stack;
  }

  @Override
  public void broadcastChanges() {
    if (this.available.getAsBoolean() && !Objects.equals(this.displayed, this.progress.get())) {
      this.render();
    }
    super.broadcastChanges();
  }

  @Override
  public boolean stillValid(Player player) {
    return player == this.viewer
        && this.available.getAsBoolean()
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
    if (type == ClickType.PICKUP && button == 0) {
      if (slot == 26) {
        this.viewer.closeContainer();
        return;
      }
      if (slot == 22) {
        this.render();
      }
    }
    this.broadcastFullState();
  }

  record Progress(
      long starts,
      boolean catalogEnabled,
      boolean automaticEnabled,
      String selectionMode,
      Map<String, Double> weights) {
    Progress(long starts, boolean catalogEnabled, boolean automaticEnabled) {
      this(starts, catalogEnabled, automaticEnabled, "cycle", Map.of());
    }

    Progress {
      weights = Map.copyOf(weights);
    }

    int remaining() {
      return RaidAutomaticCatalog.slotsUntilSpecial(this.starts);
    }

    List<String> lines() {
      if ("weighted".equals(this.selectionMode)) {
        ArrayList<String> lines = new ArrayList<>();
        lines.add("Raids automáticas iniciadas: " + this.starts);
        lines.add("Seleção por chances: não há contagem até especial.");
        for (String id : RaidCatalogSettings.ORDER) {
          lines.add(id + ": " + String.valueOf(this.weights.getOrDefault(id, 0.0)) + "%");
        }
        lines.add("Sem espécies elegíveis: chance redistribuída entre as disponíveis.");
        lines.add(
            this.catalogEnabled
                ? "Catálogo automático: ativado"
                : "Catálogo automático: desativado");
        lines.add(
            this.automaticEnabled
                ? "Agendamento automático: ativado"
                : "Agendamento automático: desativado");
        lines.add("Raids manuais não usam estas chances.");
        return List.copyOf(lines);
      }
      int remaining = this.remaining();
      return List.of(
          "Raids automáticas iniciadas: " + this.starts,
          "Progresso do ciclo: " + (20 - remaining) + "/20",
          remaining == 1
              ? "A próxima raid automática será especial!"
              : "Faltam " + remaining + " raids automáticas até a especial (incluindo ela).",
          "Raids comuns antes da especial: " + (remaining - 1),
          this.catalogEnabled
              ? "Catálogo automático: ativado"
              : "Catálogo desativado: ciclo especial não será usado.",
          this.automaticEnabled
              ? "Agendamento automático: ativado"
              : "Agendamento automático desativado: contador pausado.",
          "Raids manuais não contam; não é necessário vencer.",
          "Lendários, míticos, Ultra Beasts e Paradox.",
          "Sem especial elegível, o início é adiado.");
    }
  }
}
