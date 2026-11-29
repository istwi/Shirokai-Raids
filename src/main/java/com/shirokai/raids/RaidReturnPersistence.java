package com.shirokai.raids;

import com.shirokai.raids.mixin.PlayerListAccessor;
import java.io.IOException;
import java.nio.file.Path;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;

final class RaidReturnPersistence {
  RaidReturnPersistence() {}

  static void saveAndVerify(MinecraftServer server, ServerPlayer player) throws IOException {
    ((PlayerListAccessor) ((Object) server.getPlayerList())).shirokaiSavePlayer(player);
    Path file =
        server
            .getWorldPath(LevelResource.ROOT)
            .resolve("playerdata/" + String.valueOf(player.getUUID()) + ".dat");
    CompoundTag saved = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
    ListTag pos = saved.getList("Pos", 6);
    if (!saved.getString("Dimension").equals(player.serverLevel().dimension().location().toString())
        || pos.size() != 3
        || Math.abs(pos.getDouble(0) - player.getX()) > 1.0E-6
        || Math.abs(pos.getDouble(1) - player.getY()) > 1.0E-6
        || Math.abs(pos.getDouble(2) - player.getZ()) > 1.0E-6) {
      throw new IOException("Posição de retorno não confirmada em playerdata; origem preservada");
    }
  }
}
