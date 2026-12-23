package com.dotnettoolsmanager;

import com.intellij.openapi.components.Service;
import com.intellij.openapi.vfs.VirtualFile;

@Service(Service.Level.PROJECT)
public final class ToolWindowState {
  private ToolManagerPanel panel;
  private VirtualFile manifest;

  public ToolWindowState(com.intellij.openapi.project.Project project) {}

  void select(VirtualFile file) {
    manifest = file;
    if (panel != null) panel.loadManifest(file);
  }

  void setPanel(ToolManagerPanel value) {
    panel = value;
    if (manifest != null) panel.loadManifest(manifest);
  }
}
