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
import javax.swing.JTextField;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.jetbrains.annotations.Nullable;

public final class NuGetPackageSearchDialog extends DialogWrapper {
  private final JTextField queryField = new JTextField();
  private final JComboBox<NuGetPackageSearchService.PackageMatch> results = new JComboBox<>();
  private final JBLabel description = new JBLabel("Type a package name to search NuGet.");
  private final JBLabel status = new JBLabel(" ");
  private final AsyncProcessIcon loadingIcon = new AsyncProcessIcon("NuGet package search");
  private final Timer debounceTimer;
  private final Path workingDirectory;
  private int searchSequence;

  public NuGetPackageSearchDialog(Project project, Path workingDirectory) {
    super(project, true);
    this.workingDirectory = workingDirectory;
    setTitle("Search NuGet for a .NET Tool");
    setResizable(true);
    loadingIcon.setPaintPassiveIcon(false);
    loadingIcon.suspend();
    loadingIcon.setVisible(false);
    Disposer.register(getDisposable(), loadingIcon);
    debounceTimer = new Timer(300, event -> searchPackages());
    debounceTimer.setRepeats(false);
    init();
    getPeer().getWindow().setMinimumSize(new Dimension(580, 230));
  }

  public static @Nullable NuGetPackageSearchService.PackageMatch showAndGetSelection(
      Project project, Path workingDirectory) {
    NuGetPackageSearchDialog dialog = new NuGetPackageSearchDialog(project, workingDirectory);
    return dialog.showAndGet() ? dialog.getSelectedPackage() : null;
  }

  public @Nullable NuGetPackageSearchService.PackageMatch getSelectedPackage() {
    return (NuGetPackageSearchService.PackageMatch) results.getSelectedItem();
  }

  @Override
  protected JComponent createCenterPanel() {
    JPanel panel = new JPanel(new BorderLayout(0, 8));
    panel.setBorder(JBUI.Borders.empty(8));
    panel.setPreferredSize(new Dimension(560, 150));

    JPanel searchPanel = new JPanel(new BorderLayout(0, 6));
    searchPanel.add(new JBLabel("Package name"), BorderLayout.NORTH);
    searchPanel.add(queryField, BorderLayout.CENTER);
    panel.add(searchPanel, BorderLayout.NORTH);

    JPanel resultPanel = new JPanel(new BorderLayout(0, 6));
    results.setMaximumRowCount(8);
    results.setPrototypeDisplayValue(new NuGetPackageSearchService.PackageMatch(
        "Longest.Package.Id.For.Layout", "9999.9999.9999", ""));
    Dimension resultSize = new Dimension(520, results.getPreferredSize().height);
    results.setPreferredSize(resultSize);
    results.setMaximumSize(resultSize);
    JPanel resultsPanel = new JPanel(new GridBagLayout());
    GridBagConstraints resultsConstraints = new GridBagConstraints();
    resultsConstraints.anchor = GridBagConstraints.NORTHWEST;
    resultsConstraints.fill = GridBagConstraints.NONE;
    resultsConstraints.weightx = 1;
    resultsConstraints.weighty = 1;
    resultsPanel.add(results, resultsConstraints);
    resultPanel.add(resultsPanel, BorderLayout.NORTH);
    resultPanel.add(description, BorderLayout.CENTER);
    JPanel statusPanel = new JPanel(new BorderLayout(6, 0));
    statusPanel.add(loadingIcon, BorderLayout.WEST);
    statusPanel.add(status, BorderLayout.CENTER);
    resultPanel.add(statusPanel, BorderLayout.SOUTH);
    panel.add(resultPanel, BorderLayout.CENTER);

    results.setEnabled(false);
    results.addActionListener(event -> updateDescription());
    queryField.getDocument().addDocumentListener(new DocumentListener() {
      @Override
      public void insertUpdate(DocumentEvent event) {
        scheduleSearch();
      }

      @Override
      public void removeUpdate(DocumentEvent event) {
        scheduleSearch();
      }

      @Override
      public void changedUpdate(DocumentEvent event) {
        scheduleSearch();
      }
    });
    return panel;
  }

  @Override
  public JComponent getPreferredFocusedComponent() {
    return queryField;
  }

  private void scheduleSearch() {
    searchSequence++;
    debounceTimer.restart();
    setOKActionEnabled(false);
    status.setText(queryField.getText().isBlank() ? " " : "Waiting to search NuGet…");
    setLoading(false);
    results.setEnabled(false);
    results.setModel(new DefaultComboBoxModel<>());
    description.setText(" ");
  }

  private void searchPackages() {
    String query = queryField.getText().trim();
    int requestSequence = searchSequence;
    if (query.isEmpty()) {
      status.setText("Type a package name to search NuGet.");
      setLoading(false);
      return;
    }

    status.setText("Searching NuGet…");
    setLoading(true);
    CompletableFuture.supplyAsync(() -> {
          try {
            return NuGetPackageSearchService.search(query, workingDirectory);
          } catch (Exception exception) {
            throw new RuntimeException(exception.getMessage(), exception);
          }
        })
        .whenComplete((matches, failure) -> ApplicationManager.getApplication()
            .invokeLater(
                () -> {
                  if (isDisposed() || requestSequence != searchSequence) return;
                  setLoading(false);
                  if (failure != null) {
                    results.setEnabled(false);
                    status.setText("NuGet search failed: " + rootMessage(failure));
                    setOKActionEnabled(false);
                    return;
                  }
                  showResults(matches);
                },
                ModalityState.any()));
  }

  private void showResults(List<NuGetPackageSearchService.PackageMatch> matches) {
    DefaultComboBoxModel<NuGetPackageSearchService.PackageMatch> model =
        new DefaultComboBoxModel<>();
    matches.forEach(model::addElement);
    results.setModel(model);
    results.setEnabled(!matches.isEmpty());
    if (!matches.isEmpty()) {
      results.setSelectedIndex(0);
      status.setText(matches.size() + " NuGet package(s). Best match selected.");
      setOKActionEnabled(true);
    } else {
      status.setText("No NuGet packages found.");
      setOKActionEnabled(false);
    }
    updateDescription();
  }

  private void updateDescription() {
    NuGetPackageSearchService.PackageMatch selected = getSelectedPackage();
    description.setText(
        selected == null || selected.description().isBlank()
            ? " "
            : "<html><body style='width: 520px'>" + escapeHtml(selected.description())
                + "</body></html>");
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

  private static String escapeHtml(String value) {
    return value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;");
  }
}
