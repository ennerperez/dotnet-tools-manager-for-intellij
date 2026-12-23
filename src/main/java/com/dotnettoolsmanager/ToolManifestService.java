package com.dotnettoolsmanager;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.intellij.openapi.vfs.VirtualFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class ToolManifestService {
  record Tool(String id, String version) {}

  static boolean isManifest(VirtualFile file) {
    return file != null && file.getName().equalsIgnoreCase("dotnet-tools.json");
  }

  static List<Tool> read(VirtualFile file) throws IOException {
    String json = new String(file.contentsToByteArray(), StandardCharsets.UTF_8);
    return parse(json);
  }

  static List<Tool> parse(String json) {
    JsonObject root = JsonParser.parseString(json).getAsJsonObject();
    JsonElement toolsElement = root.get("tools");
    List<Tool> tools = new ArrayList<>();
    if (toolsElement == null || !toolsElement.isJsonObject()) return tools;

    for (var entry : toolsElement.getAsJsonObject().entrySet()) {
      String version = entry.getValue().getAsJsonObject().get("version").getAsString();
      tools.add(new Tool(entry.getKey(), version));
    }
    return tools;
  }
}
