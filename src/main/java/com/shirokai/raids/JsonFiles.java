package com.shirokai.raids;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;

final class JsonFiles {
  private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

  JsonFiles() {}

  static <T> T copy(T value, Class<T> type) {
    return GSON.fromJson(GSON.toJson(value), type);
  }

  static <T> T read(Path path, Class<T> type) throws IOException {
    if (!Files.isRegularFile(path, new LinkOption[0])) {
      throw new IOException("Arquivo ausente ou inválido: " + String.valueOf(path));
    }
    try {
      T value = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), type);
      if (value == null) {
        throw new IOException("JSON vazio: " + String.valueOf(path));
      }
      return value;
    } catch (RuntimeException e) {
      throw new IOException("JSON inválido: " + String.valueOf(path), e);
    }
  }

  /*
   * WARNING - Removed try catching itself - possible behaviour change.
   */
  static void write(Path path, Object value) throws IOException {
    Files.createDirectories(path.getParent(), new FileAttribute[0]);
    Path temporary =
        Files.createTempFile(
            path.getParent(), path.getFileName().toString(), ".tmp", new FileAttribute[0]);
    try {
      Files.writeString(
          temporary, (CharSequence) GSON.toJson(value), StandardCharsets.UTF_8, new OpenOption[0]);
      try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE); ) {
        channel.force(true);
      }
      Files.move(
          temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    } finally {
      Files.deleteIfExists(temporary);
    }
  }

  static void defaultFile(Path path, Object value) throws IOException {
    if (!Files.exists(path, new LinkOption[0])) {
      JsonFiles.write(path, value);
    }
  }
}
