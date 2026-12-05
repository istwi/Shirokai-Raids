package com.shirokai.raids;

import com.shirokai.raids.mixin.PlayerListAccessor;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

final class RaidReturnPersistence {
  RaidReturnPersistence() {}

  static void saveAndVerify(MinecraftServer server, ServerPlayer player) throws IOException {
    Vec3 expected = player.position();
    String dimension = player.serverLevel().dimension().location().toString();
    ((PlayerListAccessor) server.getPlayerList()).shirokaiSavePlayer(player);
    Path file =
        server
            .getWorldPath(LevelResource.PLAYER_DATA_DIR)
            .resolve(player.getUUID() + ".dat");
    CompoundTag saved = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
    if (saved == null) throw new IOException("Arquivo do jogador ausente após o salvamento");
    ListTag pos = saved.getList("Pos", Tag.TAG_DOUBLE);
    if (dimension.equals(saved.getString("Dimension")) && pos.size() == 3) {
      Vec3 actual = new Vec3(pos.getDouble(0), pos.getDouble(1), pos.getDouble(2));
      if (actual.distanceToSqr(expected) <= 1.0E-12
          && dimension.equals(player.serverLevel().dimension().location().toString())
          && player.position().distanceToSqr(expected) <= 1.0E-12) return;
    }
    throw new IOException("Posição de retorno não confirmada em playerdata; origem preservada");
  }
}
