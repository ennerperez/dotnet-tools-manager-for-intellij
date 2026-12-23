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
  private final Timer debounceTimer;
  private int searchSequence;

  public NuGetPackageSearchDialog(Project project) {
    super(project, true);
    setTitle("Search NuGet for a .NET Tool");
    setResizable(true);
    debounceTimer = new Timer(300, event -> searchPackages());
    debounceTimer.setRepeats(false);
    init();
  }

  public static @Nullable NuGetPackageSearchService.PackageMatch showAndGetSelection(
      Project project) {
    NuGetPackageSearchDialog dialog = new NuGetPackageSearchDialog(project);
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
    resultPanel.add(results, BorderLayout.NORTH);
    resultPanel.add(description, BorderLayout.CENTER);
    resultPanel.add(status, BorderLayout.SOUTH);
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
    status.setText(queryField.getText().isBlank() ? " " : "Searching NuGet…");
    results.setEnabled(false);
    results.setModel(new DefaultComboBoxModel<>());
    description.setText(" ");
  }

  private void searchPackages() {
    String query = queryField.getText().trim();
    int requestSequence = searchSequence;
    if (query.isEmpty()) {
      status.setText("Type a package name to search NuGet.");
      return;
    }

    CompletableFuture.supplyAsync(() -> {
          try {
            return NuGetPackageSearchService.search(query);
          } catch (Exception exception) {
            throw new RuntimeException(exception.getMessage(), exception);
          }
        })
        .whenComplete((matches, failure) -> ApplicationManager.getApplication().invokeLater(() -> {
          if (!isShowing() || requestSequence != searchSequence) return;
          if (failure != null) {
            results.setEnabled(false);
            status.setText("NuGet search failed: " + rootMessage(failure));
            setOKActionEnabled(false);
            return;
          }
          showResults(matches);
        }));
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
