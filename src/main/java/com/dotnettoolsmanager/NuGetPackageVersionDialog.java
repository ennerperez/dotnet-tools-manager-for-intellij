package com.dotnettoolsmanager;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import org.jetbrains.annotations.Nullable;

public final class NuGetPackageVersionDialog extends DialogWrapper {
  private final String packageId;
  private final String currentVersion;
  private final JComboBox<String> versions = new JComboBox<>();
  private final JBLabel currentVersionLabel;
  private final JBLabel status = new JBLabel("Loading versions from NuGet…");

  private NuGetPackageVersionDialog(Project project, String packageId, String currentVersion) {
    super(project, true);
    this.packageId = packageId;
    this.currentVersion = currentVersion;
    currentVersionLabel = new JBLabel("Installed version: " + currentVersion);
    setTitle("Select NuGet Version — " + packageId);
    setResizable(true);
    init();
    setOKActionEnabled(false);
    loadVersions();
  }

  public static @Nullable String showAndGetVersion(
      Project project, String packageId, String currentVersion) {
    NuGetPackageVersionDialog dialog =
        new NuGetPackageVersionDialog(project, packageId, currentVersion);
    return dialog.showAndGet() ? dialog.getSelectedVersion() : null;
  }

  public @Nullable String getSelectedVersion() {
    Object selected = versions.getSelectedItem();
    return selected == null ? null : selected.toString();
  }

  @Override
  protected JComponent createCenterPanel() {
    JPanel panel = new JPanel(new BorderLayout(0, 8));
    panel.setBorder(JBUI.Borders.empty(8));
    panel.setPreferredSize(new Dimension(440, 110));
    panel.add(currentVersionLabel, BorderLayout.NORTH);
    panel.add(versions, BorderLayout.CENTER);
    panel.add(status, BorderLayout.SOUTH);
    versions.setEnabled(false);
    versions.addActionListener(event -> updateOkState());
    return panel;
  }

  @Override
  public JComponent getPreferredFocusedComponent() {
    return versions;
  }

  private void loadVersions() {
    CompletableFuture.supplyAsync(() -> {
          try {
            return NuGetPackageSearchService.getStableVersions(packageId);
          } catch (Exception exception) {
            throw new RuntimeException(exception.getMessage(), exception);
          }
        })
        .whenComplete((availableVersions, failure) -> ApplicationManager.getApplication()
            .invokeLater(() -> {
              if (!isShowing()) return;
              if (failure != null) {
                versions.setEnabled(false);
                status.setText("NuGet version lookup failed: " + rootMessage(failure));
                setOKActionEnabled(false);
                return;
              }
              showVersions(availableVersions);
            }));
  }

  private void showVersions(List<String> availableVersions) {
    DefaultComboBoxModel<String> model = new DefaultComboBoxModel<>();
    availableVersions.forEach(model::addElement);
    versions.setModel(model);
    versions.setEnabled(!availableVersions.isEmpty());
    if (availableVersions.isEmpty()) {
      status.setText("NuGet returned no stable versions.");
      setOKActionEnabled(false);
      return;
    }

    int currentIndex = availableVersions.indexOf(currentVersion);
    versions.setSelectedIndex(currentIndex >= 0 ? Math.max(0, currentIndex - 1) : 0);
    status.setText(availableVersions.size() + " stable version(s), newest first.");
    updateOkState();
  }

  private void updateOkState() {
    String selectedVersion = getSelectedVersion();
    setOKActionEnabled(selectedVersion != null && !selectedVersion.equals(currentVersion));
  }

  private static String rootMessage(Throwable failure) {
    Throwable cause = failure;
    while (cause.getCause() != null) cause = cause.getCause();
    String message = cause.getMessage();
    return message == null || message.isBlank() ? "Could not reach the NuGet feed." : message;
  }
}
