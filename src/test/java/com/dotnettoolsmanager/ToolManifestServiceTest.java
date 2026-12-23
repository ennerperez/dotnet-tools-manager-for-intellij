package com.dotnettoolsmanager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class ToolManifestServiceTest {
  @Test
  void parsesToolsFromManifestJson() {
    List<ToolManifestService.Tool> tools = ToolManifestService.parse("""
            {
              "version": 1,
              "isRoot": true,
              "tools": {
                "dotnet-ef": { "version": "9.0.1", "commands": ["dotnet-ef"] },
                "dotnet-outdated-tool": { "version": "4.6.4" }
              }
            }
            """);

    assertEquals(
        List.of(
            new ToolManifestService.Tool("dotnet-ef", "9.0.1"),
            new ToolManifestService.Tool("dotnet-outdated-tool", "4.6.4")),
        tools);
  }

  @Test
  void returnsEmptyListWhenToolsPropertyIsMissing() {
    assertTrue(ToolManifestService.parse("{\"version\": 1}").isEmpty());
  }

  @Test
  void returnsEmptyListWhenToolsPropertyIsNotAnObject() {
    assertTrue(ToolManifestService.parse("{\"tools\": []}").isEmpty());
  }
}
