package com.shirokai.raids;

import static com.shirokai.raids.RaidMessages.msg;

import java.util.List;
import java.util.function.BiConsumer;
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
  private static final int JOIN = 10, LEAVE = 11, INFO = 13, RECORDS = 15;
  private final ServerPlayer viewer;
  private final boolean joined;
  private final RaidEventState.Vote vote;
  private final BiConsumer<RaidEventState.Vote, Integer> castVote;
  private final Runnable participation, refresh, records;

  static void open(
      ServerPlayer viewer,
      Supplier<List<String>> info,
      boolean joined,
      RaidEventState.Vote vote,
      BiConsumer<RaidEventState.Vote, Integer> castVote,
      Runnable participation,
      Runnable refresh,
      Runnable records) {
    viewer.openMenu(
        new SimpleMenuProvider(
            (id, inventory, player) ->
                new RaidOverviewMenu(id, viewer, info.get(), joined, vote, castVote, participation, refresh, records),
            Component.literal("Raids · Visão geral")));
  }

  private RaidOverviewMenu(
      int id,
      ServerPlayer viewer,
      List<String> info,
      boolean joined,
      RaidEventState.Vote vote,
      BiConsumer<RaidEventState.Vote, Integer> castVote,
      Runnable participation,
      Runnable refresh,
      Runnable records) {
    super(MenuType.GENERIC_9x3, id, viewer.getInventory(), new SimpleContainer(27), 3);
    this.viewer = viewer;
    this.joined = joined;
    this.vote = vote;
    this.castVote = castVote;
    this.participation = participation;
    this.records = records;
    this.refresh = refresh;
    for (int slot = 0; slot < 27; slot++) {
      if (slot < 9 || slot >= 18 || slot == 9 || slot == 17) {
        icon(slot, Items.GRAY_STAINED_GLASS_PANE, " ", List.of(), ChatFormatting.GRAY);
      }
    }
    icon(JOIN, RaidMenuIcons.cobblemon("auspicious_armor", Items.GOLDEN_CHESTPLATE),
        msg("textos.entrar_na_raid"),
        List.of(joined ? "Você já está na arena." : "Clique para ir à arena."),
        joined ? ChatFormatting.GRAY : ChatFormatting.GREEN);
    icon(LEAVE, RaidMenuIcons.cobblemon("malicious_armor", Items.NETHERITE_CHESTPLATE),
        msg("textos.sair_da_raid"),
        List.of(joined ? "Clique para voltar ao local de entrada." : "Você está fora da arena."),
        joined ? ChatFormatting.RED : ChatFormatting.GRAY);
    var details = new java.util.ArrayList<>(info);
    details.add("");
    details.add("Clique para atualizar.");
    icon(INFO, RaidMenuIcons.cobblemon("cleanse_tag", Items.PAPER),
        "Informações da raid", details, ChatFormatting.RED);
    icon(RECORDS, RaidMenuIcons.cobblemon("sachet", Items.BUNDLE),
        "Recompensas e registros",
        List.of("Veja suas pendências, histórico e rankings."), ChatFormatting.LIGHT_PURPLE);
    if (vote != null) {
      for (int i = 0; i < vote.options.size(); i++) {
        icon(21 + i, Items.PAPER, vote.options.get(i),
            List.of("Clique para votar no próximo boss."), ChatFormatting.AQUA);
      }
    }
  }

  private void icon(int slot, Item item, String name, List<String> lore, ChatFormatting color) {
    var stack = new ItemStack(item);
    stack.set(
        DataComponents.CUSTOM_NAME,
        Component.literal(name).withStyle(style -> style.withColor(color).withBold(!name.isBlank()).withItalic(false)));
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
                                        style.withColor(line.startsWith("Clique") ? ChatFormatting.AQUA : ChatFormatting.GRAY)
                                            .withItalic(false)))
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
      int option = slot - 21;
      if (vote != null && option >= 0 && option < vote.options.size()) {
        viewer.closeContainer();
        castVote.accept(vote, option);
        return;
      }
      boolean canParticipate = slot == (joined ? LEAVE : JOIN);
      if (canParticipate || slot == RECORDS || slot == INFO) {
        viewer.closeContainer();
        if (canParticipate) participation.run();
        else if (slot == RECORDS) records.run();
        else refresh.run();
        return;
      }
    }
    broadcastFullState();
  }
}
