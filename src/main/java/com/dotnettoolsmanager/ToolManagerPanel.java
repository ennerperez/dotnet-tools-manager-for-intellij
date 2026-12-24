package com.dotnettoolsmanager;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionToolbar;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import icons.RiderIcons;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.table.DefaultTableModel;

final class ToolManagerPanel extends JPanel {
  private final Project project;
  private final DefaultTableModel model =
      new DefaultTableModel(new Object[] {"Package", "Version"}, 0) {
        @Override
        public boolean isCellEditable(int row, int column) {
          return false;
        }
      };
  private final JTable table = new JTable(model);
  private final JBLabel status = new JBLabel("Open dotnet-tools.json to manage local tools.");
  private VirtualFile manifest;

  ToolManagerPanel(Project project) {
    super(new BorderLayout(0, 2));
    this.project = project;
    setBorder(JBUI.Borders.empty(2, 6));

    add(createActionsToolbar(), BorderLayout.NORTH);
    add(new JBScrollPane(table), BorderLayout.CENTER);
    add(status, BorderLayout.SOUTH);
  }

  private JComponent createActionsToolbar() {
    DefaultActionGroup actions = new DefaultActionGroup();
    actions.add(toolbarAction(
        "Add Tool",
        "Search NuGet and add a local tool",
        RiderIcons.Nuget.NugetInstall,
        this::addTool,
        this::hasManifest));
    actions.add(toolbarAction(
        "Update Tool",
        "Select a version and update the selected tool",
        RiderIcons.Nuget.Upgrade,
        this::updateTool,
        this::hasSelectedTool));
    actions.add(toolbarAction(
        "Remove Tool",
        "Remove the selected tool from the manifest",
        RiderIcons.Nuget.NugetRemove,
        this::removeTool,
        this::hasSelectedTool));
    actions.add(toolbarAction(
        "Restore Tools",
        "Restore tools from the manifest",
        RiderIcons.Nuget.Restore,
        this::restoreTools,
        this::hasManifest));
    actions.add(toolbarAction(
        "Refresh",
        "Reload tools from the manifest",
        AllIcons.Actions.Refresh,
        this::refresh,
        this::hasManifest));

    ActionToolbar toolbar =
        ActionManager.getInstance().createActionToolbar("DotNetToolManager", actions, true);
    toolbar.setMiniMode(true);
    toolbar.setMinimumButtonSize(new Dimension(24, 24));
    toolbar.setLayoutPolicy(ActionToolbar.NOWRAP_LAYOUT_POLICY);
    toolbar.adjustTheSameSize(true);
    toolbar.setTargetComponent(this);
    JComponent component = toolbar.getComponent();
    component.setBorder(JBUI.Borders.empty());
    return component;
  }

  private AnAction toolbarAction(
      String name, String description, Icon icon, Runnable action, BooleanSupplier enabled) {
    return new AnAction(name, description, icon) {
      @Override
      public void actionPerformed(AnActionEvent event) {
        action.run();
      }

      @Override
      public void update(AnActionEvent event) {
        event.getPresentation().setEnabled(enabled.getAsBoolean());
      }

      @Override
      public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.EDT;
      }
    };
  }

  private boolean hasManifest() {
    return manifest != null && manifest.isValid();
  }

  private boolean hasSelectedTool() {
    return hasManifest() && table.getSelectedRow() >= 0;
  }

  void loadManifest(VirtualFile file) {
    manifest = file;
    refresh();
  }

  private void refresh() {
    if (manifest == null || !manifest.isValid()) {
      model.setRowCount(0);
      status.setText("Open dotnet-tools.json to manage local tools.");
      return;
    }
    try {
      saveManifestDocument();
      model.setRowCount(0);
      for (ToolManifestService.Tool tool : ToolManifestService.read(manifest)) {
        model.addRow(new Object[] {tool.id(), tool.version()});
      }
      status.setText(model.getRowCount() + " local tool(s) in " + manifest.getName());
    } catch (Exception exception) {
      model.setRowCount(0);
      status.setText("Could not read manifest: " + exception.getMessage());
    }
  }

  private void addTool() {
    if (!ensureManifest()) return;
    NuGetPackageSearchService.PackageMatch selected = NuGetPackageSearchDialog.showAndGetSelection(
        project, manifest.getParent().toNioPath());
    if (selected == null) return;
    run(
        "Adding " + selected.id() + "…",
        List.of(
            "dotnet",
            "tool",
            "install",
            selected.id(),
            "--version",
            selected.version(),
            "--tool-manifest",
            manifest.getPath()),
        true);
  }

  private void updateTool() {
    int row = table.getSelectedRow();
    if (!ensureManifest() || row < 0) {
      status.setText("Select a package to update.");
      return;
    }
    int modelRow = table.convertRowIndexToModel(row);
    String id = model.getValueAt(modelRow, 0).toString();
    String currentVersion = model.getValueAt(modelRow, 1).toString();
    String selectedVersion = NuGetPackageVersionDialog.showAndGetVersion(
        project, id, currentVersion, manifest.getParent().toNioPath());
    if (selectedVersion == null) return;
    List<String> command = new ArrayList<>(List.of(
        "dotnet",
        "tool",
        "update",
        id,
        "--version",
        selectedVersion,
        "--tool-manifest",
        manifest.getPath()));
    if (NuGetPackageSearchService.isVersionLower(selectedVersion, currentVersion)) {
      command.add("--allow-downgrade");
    }
    run("Updating " + id + " to " + selectedVersion + "…", command, true);
  }

  private void removeTool() {
    int row = table.getSelectedRow();
    if (!ensureManifest() || row < 0) {
      status.setText("Select a package to remove.");
      return;
    }
    String id = model.getValueAt(table.convertRowIndexToModel(row), 0).toString();
    int answer = Messages.showYesNoDialog(
        project,
        "Remove " + id + " from this manifest?",
        "Remove .NET Tool",
        Messages.getQuestionIcon());
    if (answer == Messages.YES) {
      run(
          "Removing " + id + "…",
          List.of("dotnet", "tool", "uninstall", id, "--tool-manifest", manifest.getPath()),
          true);
    }
  }

  private void restoreTools() {
    if (!ensureManifest()) return;
    run(
        "Restoring local tools…",
        List.of("dotnet", "tool", "restore", "--tool-manifest", manifest.getPath()),
        true);
  }

  private boolean ensureManifest() {
    if (manifest == null || !manifest.isValid()) {
      status.setText("Open dotnet-tools.json first.");
      return false;
    }
    saveManifestDocument();
    return true;
  }

  private void saveManifestDocument() {
    var document = FileDocumentManager.getInstance().getDocument(manifest);
    if (document != null) FileDocumentManager.getInstance().saveDocument(document);
  }

  private void run(String message, List<String> command, boolean reloadAfter) {
    status.setText(message);
    new Thread(
            () -> {
              String output;
              int exitCode;
              try {
                Process process = new ProcessBuilder(command)
                    .directory(manifest.getParent().toNioPath().toFile())
                    .redirectErrorStream(true)
                    .start();
                StringBuilder text = new StringBuilder();
                try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                  String line;
                  while ((line = reader.readLine()) != null) text.append(line).append('\n');
                }
                if (!process.waitFor(5, TimeUnit.MINUTES)) {
                  process.destroyForcibly();
                  throw new IllegalStateException("dotnet command timed out.");
                }
                output = text.toString().trim();
                exitCode = process.exitValue();
              } catch (Exception exception) {
                output =
                    exception.getMessage() == null ? exception.toString() : exception.getMessage();
                exitCode = -1;
              }

              String result = output;
              int code = exitCode;
              ApplicationManager.getApplication().invokeLater(() -> {
                if (manifest != null && manifest.isValid()) manifest.refresh(false, false);
                if (code == 0) {
                  status.setText(result.isBlank() ? "Done." : result);
                  if (reloadAfter) refresh();
                } else {
                  status.setText("Command failed (" + code + "). See details.");
                  Messages.showErrorDialog(
                      project,
                      result.isBlank() ? "dotnet command failed." : result,
                      ".NET Tool Manager");
                }
              });
            },
            "dotnet-tool-manager-command")
        .start();
  }
}
