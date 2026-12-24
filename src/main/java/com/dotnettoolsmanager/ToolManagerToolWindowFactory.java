package com.dotnettoolsmanager;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.icons.AllIcons;
import com.intellij.ui.content.ContentFactory;
import org.jetbrains.annotations.NotNull;

public final class ToolManagerToolWindowFactory implements ToolWindowFactory {
  @Override
  public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
    toolWindow.setIcon(AllIcons.Toolwindows.ToolWindowServices);
    ToolManagerPanel panel = new ToolManagerPanel(project);
    project.getService(ToolWindowState.class).setPanel(panel);
    toolWindow
        .getContentManager()
        .addContent(ContentFactory.getInstance().createContent(panel, "", false));
  }
}
