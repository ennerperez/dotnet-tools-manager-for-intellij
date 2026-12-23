package com.dotnettoolsmanager;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import javax.swing.JButton;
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
    super(new BorderLayout(0, 8));
    this.project = project;
    setBorder(JBUI.Borders.empty(10));

    JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
    JButton add = new JButton("Add");
    JButton update = new JButton("Update");
    JButton remove = new JButton("Remove");
    JButton restore = new JButton("Restore");
    JButton refresh = new JButton("Refresh");
    actions.add(add);
    actions.add(update);
    actions.add(remove);
    actions.add(restore);
    actions.add(refresh);
    add(actions, BorderLayout.NORTH);
    add(new JBScrollPane(table), BorderLayout.CENTER);
    add(status, BorderLayout.SOUTH);

    add.addActionListener(event -> addTool());
    update.addActionListener(event -> updateTool());
    remove.addActionListener(event -> removeTool());
    restore.addActionListener(event -> restoreTools());
    refresh.addActionListener(event -> refresh());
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
    NuGetPackageSearchService.PackageMatch selected =
        NuGetPackageSearchDialog.showAndGetSelection(project, manifest.getParent().toNioPath());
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
    String selectedVersion =
        NuGetPackageVersionDialog.showAndGetVersion(
            project, id, currentVersion, manifest.getParent().toNioPath());
    if (selectedVersion == null) return;
    run(
        "Updating " + id + " to " + selectedVersion + "…",
        List.of(
            "dotnet",
            "tool",
            "update",
            id,
            "--version",
            selectedVersion,
            "--tool-manifest",
            manifest.getPath()),
        true);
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
