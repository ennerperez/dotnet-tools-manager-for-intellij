package com.dotnettoolsmanager;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorManagerEvent;
import com.intellij.openapi.fileEditor.FileEditorManagerListener;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.StartupActivity;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowManager;
import org.jetbrains.annotations.NotNull;

public final class ToolManifestStartupActivity implements StartupActivity.DumbAware {
  @Override
  public void runActivity(@NotNull Project project) {
    project
        .getMessageBus()
        .connect(project)
        .subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, new FileEditorManagerListener() {
          @Override
          public void selectionChanged(@NotNull FileEditorManagerEvent event) {
            updateToolWindow(project, event.getNewFile());
          }
        });

    updateToolWindow(
        project,
        FileEditorManager.getInstance(project).getSelectedFiles().length == 0
            ? null
            : FileEditorManager.getInstance(project).getSelectedFiles()[0]);
  }

  private static void updateToolWindow(Project project, VirtualFile file) {
    ApplicationManager.getApplication()
        .invokeLater(
            () -> {
              if (project.isDisposed()) return;

              ToolWindow toolWindow =
                  ToolWindowManager.getInstance(project).getToolWindow(".NET Tools");
              if (toolWindow == null) return;

              if (ToolManifestService.isManifest(file)) {
                project.getService(ToolWindowState.class).select(file);
                toolWindow.show();
              } else {
                project.getService(ToolWindowState.class).select(null);
                toolWindow.hide();
              }
            },
            ModalityState.any());
  }
}
