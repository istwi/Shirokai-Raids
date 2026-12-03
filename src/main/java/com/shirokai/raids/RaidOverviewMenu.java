package com.shirokai.raids;

import static com.shirokai.raids.RaidMessages.msg;

import java.util.List;
import java.util.function.Supplier;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ItemLore;

/** Server-only information and navigation menu; no inventory manipulation. */
final class RaidOverviewMenu extends ChestMenu {
  private final ServerPlayer viewer;
  private final Runnable participation, refresh, records;

  static void open(
      ServerPlayer viewer,
      Supplier<List<String>> info,
      boolean joined,
      Runnable participation,
      Runnable refresh,
      Runnable records) {
    viewer.openMenu(
        new SimpleMenuProvider(
            (id, inventory, player) ->
                new RaidOverviewMenu(id, viewer, info.get(), joined, participation, refresh, records),
            Component.literal(msg("textos.raid_informacoes"))));
  }

  private RaidOverviewMenu(
      int id,
      ServerPlayer viewer,
      List<String> info,
      boolean joined,
      Runnable participation,
      Runnable refresh,
      Runnable records) {
    super(MenuType.GENERIC_9x3, id, viewer.getInventory(), new SimpleContainer(27), 3);
    this.viewer = viewer;
    this.participation = participation;
    this.records = records;
    this.refresh = refresh;
    for (int slot = 0; slot < 27; slot++) {
      if (slot < 9 || slot >= 18 || slot == 9 || slot == 17) {
        icon(slot, Items.GRAY_STAINED_GLASS_PANE, " ", List.of(), ChatFormatting.GRAY);
      }
    }
    icon(11, RaidMenuIcons.cobblemon(joined ? "eject_button" : "poke_ball", Items.NETHER_STAR),
        msg(joined ? "textos.sair_da_raid" : "textos.entrar_na_raid"),
        List.of(msg(joined ? "textos.retorne_ao_local_anterior_a_entrada" : "textos.teleporte_para_a_arena_do_boss")),
        joined ? ChatFormatting.RED : ChatFormatting.GREEN);
    var details = new java.util.ArrayList<>(info);
    details.add("");
    details.add(msg("textos.clique_para_atualizar_as_informacoes"));
    icon(13, RaidMenuIcons.cobblemon("pokedex_white", Items.NETHER_STAR), msg("textos.informacoes_da_raid"), details, ChatFormatting.GOLD);
    icon(15, RaidMenuIcons.cobblemon("relic_coin", Items.BOOK), "Registros da raid",
        List.of("Histórico, rankings e recompensas pendentes."), ChatFormatting.AQUA);
  }

  private void icon(int slot, Item item, String name, List<String> lore, ChatFormatting color) {
    var stack = new ItemStack(item);
    stack.set(
        DataComponents.CUSTOM_NAME,
        Component.literal(name).withStyle(style -> style.withColor(color).withItalic(false)));
    stack.set(
        DataComponents.LORE,
        new ItemLore(
            lore.stream()
                .map(
                    line ->
                        (Component)
                            Component.literal(line)
                                .withStyle(
                                    style ->
                                        style.withColor(ChatFormatting.GRAY).withItalic(false)))
                .toList()));
    getContainer().setItem(slot, stack);
  }

  @Override
  public boolean stillValid(Player player) {
    return player == viewer
        && RaidPermissions.check(viewer.createCommandSourceStack(), "shirokai.raids.use", true);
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
    if (player != viewer) return;
    if (!stillValid(player)) {
      viewer.closeContainer();
      return;
    }
    if (type == ClickType.PICKUP && button == 0) {
      if (slot == 11 || slot == 15 || slot == 13) {
        viewer.closeContainer();
        if (slot == 11) participation.run();
        else if (slot == 15) records.run();
        else refresh.run();
        return;
      }
    }
    broadcastFullState();
  }
}
