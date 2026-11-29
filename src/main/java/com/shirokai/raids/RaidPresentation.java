package com.shirokai.raids;

import java.util.Collection;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.scores.PlayerTeam;

final class RaidPresentation {
  private RaidPresentation() {}

  static void glow(Entity entity, boolean capture) {
    String name;
    ServerScoreboard scoreboard = entity.getServer().getScoreboard();
    PlayerTeam team = scoreboard.getPlayerTeam(name = capture ? "sr_capture_glow" : "sr_boss_glow");
    if (team == null) {
      team = scoreboard.addPlayerTeam(name);
    }
    team.setColor(capture ? ChatFormatting.AQUA : ChatFormatting.RED);
    scoreboard.addPlayerToTeam(entity.getScoreboardName(), team);
    entity.setGlowingTag(true);
  }

  static void clearGlow(Entity entity) {
    ServerScoreboard scoreboard = entity.getServer().getScoreboard();
    PlayerTeam team = scoreboard.getPlayersTeam(entity.getScoreboardName());
    if (team != null
        && (team.getName().equals("sr_capture_glow") || team.getName().equals("sr_boss_glow"))) {
      scoreboard.removePlayerFromTeam(entity.getScoreboardName(), team);
      if (team.getPlayers().isEmpty()) {
        scoreboard.removePlayerTeam(team);
      }
    }
  }

  static void victory(Entity boss, String name, Collection<ServerPlayer> participants) {
    ServerLevel world = (ServerLevel) boss.level();
    double x = boss.getX();
    double y = boss.getY() + (double) (boss.getBbHeight() / 2.0f);
    double z = boss.getZ();
    world.sendParticles(ParticleTypes.END_ROD, x, y, z, 12, 0.5, 0.8, 0.5, 0.025);
    world.playSound(null, x, y, z, SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.6f, 0.9f);
    for (ServerPlayer player : participants) {
      player.connection.send(new ClientboundSetTitlesAnimationPacket(10, 60, 20));
      player.connection.send(
          new ClientboundSetSubtitleTextPacket(
              RaidMessages.component(RaidMessages.msg("vitoria.subtitulo", "boss", name))));
      player.connection.send(
          new ClientboundSetTitleTextPacket(
              RaidMessages.component(RaidMessages.msg("vitoria.titulo", "boss", name))));
    }
  }
}
