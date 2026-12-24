package com.dotnettoolsmanager;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.AsyncProcessIcon;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.nio.file.Path;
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
  private final Path workingDirectory;
  private final JComboBox<String> versions = new JComboBox<>();
  private final JBLabel currentVersionLabel;
  private final JBLabel status = new JBLabel("Loading versions from NuGet…");
  private final AsyncProcessIcon loadingIcon = new AsyncProcessIcon("NuGet version lookup");

  private NuGetPackageVersionDialog(
      Project project, String packageId, String currentVersion, Path workingDirectory) {
    super(project, true);
    this.packageId = packageId;
    this.currentVersion = currentVersion;
    this.workingDirectory = workingDirectory;
    currentVersionLabel = new JBLabel("Installed version: " + currentVersion);
    setTitle("Select NuGet Version — " + packageId);
    setResizable(true);
    loadingIcon.setPaintPassiveIcon(false);
    loadingIcon.suspend();
    loadingIcon.setVisible(false);
    Disposer.register(getDisposable(), loadingIcon);
    init();
    getPeer().getWindow().setMinimumSize(new Dimension(460, 210));
    setOKActionEnabled(false);
    loadVersions();
  }

  public static @Nullable String showAndGetVersion(
      Project project, String packageId, String currentVersion, Path workingDirectory) {
    NuGetPackageVersionDialog dialog =
        new NuGetPackageVersionDialog(project, packageId, currentVersion, workingDirectory);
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
    versions.setMaximumRowCount(8);
    versions.setPrototypeDisplayValue("9999.9999.9999-preview.99999");
    Dimension versionSize = new Dimension(400, versions.getPreferredSize().height);
    versions.setPreferredSize(versionSize);
    versions.setMaximumSize(versionSize);
    JPanel versionPanel = new JPanel(new GridBagLayout());
    GridBagConstraints versionConstraints = new GridBagConstraints();
    versionConstraints.anchor = GridBagConstraints.NORTHWEST;
    versionConstraints.fill = GridBagConstraints.NONE;
    versionConstraints.weightx = 1;
    versionConstraints.weighty = 1;
    versionPanel.add(versions, versionConstraints);
    panel.add(versionPanel, BorderLayout.CENTER);
    JPanel statusPanel = new JPanel(new BorderLayout(6, 0));
    statusPanel.add(loadingIcon, BorderLayout.WEST);
    statusPanel.add(status, BorderLayout.CENTER);
    panel.add(statusPanel, BorderLayout.SOUTH);
    versions.setEnabled(false);
    versions.addActionListener(event -> updateOkState());
    return panel;
  }

  @Override
  public JComponent getPreferredFocusedComponent() {
    return versions;
  }

  private void loadVersions() {
    status.setText("Loading versions from NuGet…");
    setLoading(true);
    CompletableFuture.supplyAsync(() -> {
          try {
            return NuGetPackageSearchService.getStableVersions(packageId, workingDirectory);
          } catch (Exception exception) {
            throw new RuntimeException(exception.getMessage(), exception);
          }
        })
        .whenComplete((availableVersions, failure) -> ApplicationManager.getApplication()
            .invokeLater(
                () -> {
                  if (isDisposed()) return;
                  setLoading(false);
                  if (failure != null) {
                    versions.setEnabled(false);
                    status.setText("NuGet version lookup failed: " + rootMessage(failure));
                    setOKActionEnabled(false);
                    return;
                  }
                  showVersions(availableVersions);
                },
                ModalityState.any()));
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

  private void setLoading(boolean loading) {
    loadingIcon.setVisible(loading);
    if (loading) loadingIcon.resume();
    else loadingIcon.suspend();
  }

  private static String rootMessage(Throwable failure) {
    Throwable cause = failure;
    while (cause.getCause() != null) cause = cause.getCause();
    String message = cause.getMessage();
    return message == null || message.isBlank() ? "Could not reach the NuGet feed." : message;
  }
}
