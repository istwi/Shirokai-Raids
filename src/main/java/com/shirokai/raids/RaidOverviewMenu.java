package com.shirokai.raids;

import java.util.ArrayList;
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
  static final int PARTICIPATION = 11;
  private static final int INFO = 13, RECORDS = 15;
  enum ArenaStatus { JOINED, RECOVERING, OPEN, WAITING, UNAVAILABLE }

  private final ServerPlayer viewer;
  private final Supplier<ArenaStatus> arenaStatus;
  private ArenaStatus displayedStatus;
  private final RaidEventState.Vote vote;
  private final BiConsumer<RaidEventState.Vote, Integer> castVote;
  private final Runnable participation, refresh, records;

  static void open(
      ServerPlayer viewer,
      Supplier<List<String>> info,
      Supplier<ArenaStatus> arenaStatus,
      RaidEventState.Vote vote,
      BiConsumer<RaidEventState.Vote, Integer> castVote,
      Runnable participation,
      Runnable refresh,
      Runnable records) {
    viewer.openMenu(
        new SimpleMenuProvider(
            (id, inventory, player) ->
                new RaidOverviewMenu(id, viewer, info.get(), arenaStatus, vote, castVote, participation, refresh, records),
            Component.literal("Raids · Visão geral")));
  }

  private RaidOverviewMenu(
      int id,
      ServerPlayer viewer,
      List<String> info,
      Supplier<ArenaStatus> arenaStatus,
      RaidEventState.Vote vote,
      BiConsumer<RaidEventState.Vote, Integer> castVote,
      Runnable participation,
      Runnable refresh,
      Runnable records) {
    super(MenuType.GENERIC_9x3, id, viewer.getInventory(), new SimpleContainer(27), 3);
    this.viewer = viewer;
    this.arenaStatus = arenaStatus;
    this.vote = vote;
    this.castVote = castVote;
    this.participation = participation;
    this.records = records;
    this.refresh = refresh;
    for (int slot = 0; slot < 27; slot++) {
      if (slot == PARTICIPATION || slot == INFO || slot == RECORDS) continue;
      icon(slot, Items.GRAY_STAINED_GLASS_PANE, " ", ChatFormatting.GRAY, List.of());
    }
    updateParticipation();

    List<Component> details = new ArrayList<>();
    details.add(line("Evento atual · Agenda", ChatFormatting.GRAY));
    details.add(Component.empty());
    for (String detail : info) {
      details.add(line(detail, ChatFormatting.YELLOW));
    }
    details.add(Component.empty());
    details.add(line("➜ Clique para atualizar", ChatFormatting.GOLD));
    icon(INFO, RaidMenuIcons.cobblemon("cleanse_tag", Items.PAPER),
        "✦ Informações da raid", ChatFormatting.GOLD, details);
    icon(RECORDS, RaidMenuIcons.cobblemon("sachet", Items.BUNDLE),
        "✦ Recompensas e registros", ChatFormatting.LIGHT_PURPLE,
        List.of(line("Histórico · Rankings", ChatFormatting.GRAY),
            Component.empty(),
            line("Consulte seus resultados e", ChatFormatting.LIGHT_PURPLE),
            line("resgate recompensas pendentes.", ChatFormatting.LIGHT_PURPLE),
            Component.empty(),
            line("➜ Clique para consultar", ChatFormatting.LIGHT_PURPLE)));
    if (vote != null) {
      for (int i = 0; i < vote.options.size(); i++) {
        icon(21 + i, Items.PAPER, vote.options.get(i), ChatFormatting.AQUA,
            List.of(line("Clique para votar no próximo boss.", ChatFormatting.GRAY)));
      }
    }
  }

  private void updateParticipation() {
    ArenaStatus status = arenaStatus.get();
    if (status == displayedStatus) return;
    displayedStatus = status;
    boolean leaving = status == ArenaStatus.JOINED || status == ArenaStatus.RECOVERING;
    ChatFormatting accent = leaving ? ChatFormatting.DARK_PURPLE : ChatFormatting.GOLD;
    List<Component> lore = new ArrayList<>();
    lore.add(switch (status) {
      case JOINED -> line("Você está na arena", ChatFormatting.LIGHT_PURPLE);
      case RECOVERING -> line("Retorno pendente", ChatFormatting.YELLOW);
      case OPEN -> line("Entrada liberada", ChatFormatting.GREEN);
      case WAITING -> line("Raid ainda não iniciada", ChatFormatting.RED);
      case UNAVAILABLE -> line("Entrada indisponível", ChatFormatting.RED);
    });
    lore.add(Component.empty());
    if (status == ArenaStatus.JOINED) {
      lore.add(line("Retorne ao local de onde você veio.", ChatFormatting.LIGHT_PURPLE));
      lore.add(Component.empty());
      lore.add(line("➜ Clique para sair", ChatFormatting.LIGHT_PURPLE));
    } else if (status == ArenaStatus.RECOVERING) {
      lore.add(line("A entrada será liberada após a recuperação.", ChatFormatting.YELLOW));
      lore.add(Component.empty());
      lore.add(line("➜ Clique para verificar o retorno", ChatFormatting.LIGHT_PURPLE));
    } else if (status == ArenaStatus.OPEN) {
      lore.add(line("Seus itens ficam guardados durante a raid.", ChatFormatting.YELLOW));
      lore.add(line("Ao sair, eles voltam ao seu inventário.", ChatFormatting.YELLOW));
      lore.add(Component.empty());
      lore.add(line("➜ Clique para entrar", ChatFormatting.GOLD));
    } else if (status == ArenaStatus.WAITING) {
      lore.add(line("A entrada abre quando a raid começar.", ChatFormatting.YELLOW));
    }
    icon(PARTICIPATION,
        leaving
            ? RaidMenuIcons.cobblemon("malicious_armor", Items.NETHERITE_CHESTPLATE)
            : RaidMenuIcons.cobblemon("auspicious_armor", Items.GOLDEN_CHESTPLATE),
        status == ArenaStatus.RECOVERING ? "✦ Recuperar retorno"
            : leaving ? "✦ Sair da arena" : "✦ Entrar na arena", accent, lore);
  }

  private static Component line(String text, ChatFormatting color) {
    return Component.literal(text).withStyle(style -> style.withColor(color).withItalic(false));
  }

  private void icon(int slot, Item item, String name, ChatFormatting color, List<Component> lore) {
    var stack = new ItemStack(item);
    stack.set(DataComponents.CUSTOM_NAME,
        Component.literal(name).withStyle(
            style -> style.withColor(color).withBold(!name.isBlank()).withItalic(false)));
    stack.set(DataComponents.LORE, new ItemLore(lore));
    getContainer().setItem(slot, stack);
  }

  @Override
  public void broadcastChanges() {
    updateParticipation();
    super.broadcastChanges();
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
      if (slot == PARTICIPATION && arenaStatus.get() != displayedStatus) {
        broadcastChanges();
        return;
      }
      boolean canParticipate = slot == PARTICIPATION
          && (displayedStatus == ArenaStatus.OPEN
              || displayedStatus == ArenaStatus.JOINED
              || displayedStatus == ArenaStatus.RECOVERING);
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
