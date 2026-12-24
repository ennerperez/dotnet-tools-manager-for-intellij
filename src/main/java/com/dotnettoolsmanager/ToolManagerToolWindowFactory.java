package com.dotnettoolsmanager;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowFactory;
import com.intellij.ui.content.ContentFactory;
import java.lang.reflect.Field;
import javax.swing.Icon;
import org.jetbrains.annotations.NotNull;

public final class ToolManagerToolWindowFactory implements ToolWindowFactory {
  private static final String[] NUGET_TOOL_WINDOW_ICON_OWNERS = {
    "icons.RiderIcons$ToolWindows", "icons.RiderIcons$Toolwindows"
  };

  @Override
  public void createToolWindowContent(@NotNull Project project, @NotNull ToolWindow toolWindow) {
    toolWindow.setIcon(getNugetToolWindowIcon());
    ToolManagerPanel panel = new ToolManagerPanel(project);
    project.getService(ToolWindowState.class).setPanel(panel);
    toolWindow
        .getContentManager()
        .addContent(ContentFactory.getInstance().createContent(panel, "", false));
  }

  private static Icon getNugetToolWindowIcon() {
    for (String iconOwner : NUGET_TOOL_WINDOW_ICON_OWNERS) {
      try {
        Field icon = Class.forName(iconOwner).getField("ToolWindowNuGet");
        return (Icon) icon.get(null);
      } catch (ReflectiveOperationException ignored) {
        // Rider changed the generated nested class name between platform releases.
      }
    }
    throw new IllegalStateException("Rider NuGet tool window icon is unavailable.");
  }
}
