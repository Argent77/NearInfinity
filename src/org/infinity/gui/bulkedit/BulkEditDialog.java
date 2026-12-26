// Near Infinity - An Infinity Engine Browser and Editor
// Copyright (C) 2001 Jon Olav Hauglid
// See LICENSE.txt for license information

package org.infinity.gui.bulkedit;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.table.DefaultTableModel;

import org.infinity.datatype.Flag;
import org.infinity.gui.StructViewer;
import org.infinity.gui.bulkedit.BulkEditModel.Change;
import org.infinity.gui.bulkedit.BulkEditModel.Field;
import org.infinity.gui.bulkedit.BulkEditModel.ValueKind;
import org.infinity.icon.Icons;
import org.infinity.resource.Profile;
import org.infinity.util.Logger;

/**
 * Dialog for editing the same field(s) in several selected structures at once. The first step collects the fields to
 * change and the new values; the second step shows the resulting changes, which can be confirmed, reworked or
 * cancelled.
 */
public final class BulkEditDialog extends JDialog {
  private static final String CARD_FORM = "Form";
  private static final String CARD_REVIEW = "Review";
  private static final String CARD_INPUT = "Input";
  private static final String CARD_EDITOR = "Editor";
  private static final int OLD_VALUE_WIDTH = 320;

  private final BulkEditModel model;
  private final CardLayout cards = new CardLayout();
  private final JPanel root = new JPanel(cards);
  private final Map<Field, RowControls> rows = new LinkedHashMap<>();
  private final JLabel reviewSummary = new JLabel();
  private final DefaultTableModel reviewModel = new DefaultTableModel(
      new Object[] { "Structure", "Field", "Old value", "New value" }, 0) {
    @Override
    public boolean isCellEditable(int row, int column) {
      return false;
    }
  };
  private final JTable reviewTable = new JTable(reviewModel);
  private List<Change> changes;

  /**
   * Creates the dialog.
   *
   * @param owner The parent window.
   * @param model The bulk edit model containing the selected structures.
   */
  public BulkEditDialog(Window owner, BulkEditModel model) {
    super(owner, "Bulk edit - " + model.getStructs().size() + " structures", Dialog.ModalityType.APPLICATION_MODAL);
    this.model = model;
    root.add(createFormCard(), CARD_FORM);
    root.add(createReviewCard(), CARD_REVIEW);
    getContentPane().add(root);
    cards.show(root, CARD_FORM);
    setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
    bindEscape(this, () -> dispose());
    pack();
    setLocationRelativeTo(owner);
  }

  /** Makes the ESC key run the specified action while the dialog has the focus. */
  private static void bindEscape(JDialog dialog, Runnable action) {
    dialog.getRootPane().registerKeyboardAction(e -> action.run(),
        KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
  }

  // --------------------------- Form ---------------------------

  private JPanel createFormCard() {
    final JPanel panel = new JPanel(new BorderLayout());

    final JLabel header = new JLabel("<html>Check the fields to change and enter their new value. "
        + "Right-click a raw field to choose how it is edited.</html>");
    header.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));

    final JPanel grid = new JPanel(new GridBagLayout());
    grid.setBorder(BorderFactory.createEmptyBorder(0, 4, 4, 4));
    addHeaderCell(grid, "", 0);
    addHeaderCell(grid, "Field", 1);
    addHeaderCell(grid, "Current value", 2);
    addHeaderCell(grid, "New value", 3);
    int gridRow = 1;
    for (final Field field : model.getFields()) {
      final RowControls rc = new RowControls(field);
      rc.addTo(grid, gridRow++);
      rows.put(field, rc);
    }

    final JScrollPane scroll = new JScrollPane(grid);
    scroll.setBorder(BorderFactory.createEmptyBorder());
    scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
    final Dimension pref = grid.getPreferredSize();
    scroll.setPreferredSize(new Dimension(Math.min(pref.width + 40, 960), Math.min(pref.height + 10, 560)));

    final JButton okButton = new JButton("OK", Icons.ICON_CHECK_16.getIcon());
    okButton.addActionListener(e -> onOk());
    final JButton cancelButton = new JButton("Cancel", Icons.ICON_CHECK_NOT_16.getIcon());
    cancelButton.addActionListener(e -> dispose());
    final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
    buttons.add(okButton);
    buttons.add(cancelButton);

    panel.add(header, BorderLayout.NORTH);
    panel.add(scroll, BorderLayout.CENTER);
    panel.add(buttons, BorderLayout.SOUTH);
    return panel;
  }

  private static void addHeaderCell(JPanel grid, String text, int column) {
    final GridBagConstraints gbc = new GridBagConstraints();
    gbc.gridx = column;
    gbc.gridy = 0;
    gbc.anchor = GridBagConstraints.WEST;
    gbc.insets = new Insets(2, 4, 6, 8);
    grid.add(new JLabel("<html><b>" + text + "</b></html>"), gbc);
  }

  /** Copies the state of the form controls into the model. */
  private void syncFromForm() {
    for (final RowControls rc : rows.values()) {
      rc.sync();
    }
  }

  private void onOk() {
    syncFromForm();
    try {
      changes = model.buildChanges();
    } catch (IllegalArgumentException e) {
      JOptionPane.showMessageDialog(this, e.getMessage(), "Bulk edit", JOptionPane.ERROR_MESSAGE);
      return;
    }
    fillReviewTable();
    cards.show(root, CARD_REVIEW);
  }

  /** Opens the datatype's own editor (bitmap list, color picker, resource list...) to set the value of a field. */
  private void openEditor(Field field, RowControls rc) {
    final JDialog dlg = new JDialog(this, "Set value - " + field.getName(), Dialog.ModalityType.APPLICATION_MODAL);
    final Runnable commit = () -> {
      if (model.commitEditor(field)) {
        dlg.dispose();
      } else {
        JOptionPane.showMessageDialog(dlg, "Select a value first.", "Bulk edit", JOptionPane.WARNING_MESSAGE);
      }
    };
    final ActionListener listener = e -> {
      if (StructViewer.UPDATE_VALUE.equals(e.getActionCommand())) {
        // the check boxes of a flag field (and its Select all/none buttons) must not close the dialog:
        // the value is committed with the OK button
        if (!(e.getSource() instanceof JCheckBox || e.getSource() instanceof Flag)) {
          commit.run();
        }
      }
    };
    final JButton okButton = new JButton("OK", Icons.ICON_CHECK_16.getIcon());
    okButton.addActionListener(e -> commit.run());
    final JButton cancelButton = new JButton("Cancel", Icons.ICON_CHECK_NOT_16.getIcon());
    cancelButton.addActionListener(e -> dlg.dispose());
    final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
    buttons.add(okButton);
    buttons.add(cancelButton);

    final JPanel panel = new JPanel(new BorderLayout());
    panel.add(model.createEditor(field, listener), BorderLayout.CENTER);
    panel.add(buttons, BorderLayout.SOUTH);
    dlg.add(panel);
    bindEscape(dlg, () -> dlg.dispose());
    dlg.addWindowListener(new WindowAdapter() {
      @Override
      public void windowClosed(WindowEvent e) {
        // restores the structure if the editor was not committed
        model.cancelEditor(field);
      }
    });
    dlg.pack();
    dlg.setLocationRelativeTo(this);
    SwingUtilities.invokeLater(() -> model.selectEditor(field));
    dlg.setVisible(true);
    rc.refresh();
  }

  // --------------------------- Review ---------------------------

  private JPanel createReviewCard() {
    final JPanel panel = new JPanel(new BorderLayout());

    reviewSummary.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
    reviewTable.setFillsViewportHeight(true);
    final JScrollPane scroll = new JScrollPane(reviewTable);
    scroll.setPreferredSize(new Dimension(760, 420));

    final JButton confirmButton = new JButton("Confirm", Icons.ICON_CHECK_16.getIcon());
    confirmButton.addActionListener(e -> onConfirm());
    final JButton reworkButton = new JButton("Rework", Icons.ICON_REFRESH_16.getIcon());
    reworkButton.addActionListener(e -> cards.show(root, CARD_FORM));
    final JButton cancelButton = new JButton("Cancel", Icons.ICON_CHECK_NOT_16.getIcon());
    cancelButton.addActionListener(e -> dispose());
    final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
    buttons.add(confirmButton);
    buttons.add(reworkButton);
    buttons.add(cancelButton);

    panel.add(reviewSummary, BorderLayout.NORTH);
    panel.add(scroll, BorderLayout.CENTER);
    panel.add(buttons, BorderLayout.SOUTH);
    return panel;
  }

  private void fillReviewTable() {
    reviewModel.setRowCount(0);
    for (final Change c : changes) {
      reviewModel.addRow(new Object[] { c.getOwnerName(), c.getFieldName(), c.getOldText(), c.getNewText() });
    }
    reviewSummary.setText("<html>" + changes.size() + " value(s) will be changed. <b>Confirm</b> saves them to the "
        + "structures, <b>Rework</b> returns to the form with the current values, <b>Cancel</b> discards everything."
        + "</html>");
  }

  private void onConfirm() {
    try {
      model.apply(changes);
      dispose();
    } catch (Exception e) {
      Logger.error(e);
      JOptionPane.showMessageDialog(this, "Could not apply the changes: " + e.getMessage()
          + "\nSome changes may already have been applied.", "Error", JOptionPane.ERROR_MESSAGE);
    }
  }

  /** Escapes text for use inside HTML labels. */
  private static String escapeHtml(String text) {
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }

  // --------------------------- Row controls ---------------------------

  /** Form controls of a single field. */
  private final class RowControls {
    private final Field field;
    private final JCheckBox check = new JCheckBox();
    private final JLabel nameLabel;
    private final JLabel oldLabel;
    private final JTextField input = new JTextField(16);
    private final JLabel valueLabel = new JLabel();
    private final JButton valueButton = new JButton("Set value...");
    private final JPanel valueArea = new JPanel(new CardLayout());
    private final JPopupMenu popup = new JPopupMenu();

    RowControls(Field field) {
      this.field = field;
      nameLabel = new JLabel(field.getName());
      oldLabel = new JLabel("<html><body style='width: " + OLD_VALUE_WIDTH + "px'>"
          + escapeHtml(model.getOldValueText(field)) + "</body></html>");
      input.setText(field.getInput());

      final JPanel editorPanel = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
      editorPanel.add(valueLabel);
      editorPanel.add(valueButton);
      valueArea.add(input, CARD_INPUT);
      valueArea.add(editorPanel, CARD_EDITOR);
      valueButton.addActionListener(e -> openEditor(field, this));

      check.setSelected(field.isSelected());
      check.addActionListener(e -> refresh());
      if (!field.isEditorBased()) {
        buildKindMenu();
      }

      final MouseAdapter popupListener = new MouseAdapter() {
        @Override
        public void mousePressed(MouseEvent e) {
          maybeShowPopup(e);
        }

        @Override
        public void mouseReleased(MouseEvent e) {
          maybeShowPopup(e);
        }
      };
      for (final JComponent c : new JComponent[] { nameLabel, oldLabel, input }) {
        c.addMouseListener(popupListener);
      }
      refresh();
    }

    void addTo(JPanel grid, int gridRow) {
      final GridBagConstraints gbc = new GridBagConstraints();
      gbc.gridy = gridRow;
      gbc.anchor = GridBagConstraints.WEST;
      gbc.insets = new Insets(2, 4, 2, 8);

      gbc.gridx = 0;
      grid.add(check, gbc);
      gbc.gridx = 1;
      grid.add(nameLabel, gbc);
      gbc.gridx = 2;
      grid.add(oldLabel, gbc);
      gbc.gridx = 3;
      grid.add(valueArea, gbc);
    }

    /** Shows the input control suited to the datatype of the field. It is usable only if the field is checked. */
    void refresh() {
      final boolean checked = check.isSelected();
      if (field.isEditorBased()) {
        valueLabel.setText(field.hasValue() ? field.getEditorText() : "(not set)");
        valueButton.setEnabled(checked);
        ((CardLayout) valueArea.getLayout()).show(valueArea, CARD_EDITOR);
      } else {
        input.setToolTipText(field.getKindText());
        input.setEditable(checked);
        ((CardLayout) valueArea.getLayout()).show(valueArea, CARD_INPUT);
      }
    }

    /** Copies the values of the controls into the field. */
    void sync() {
      field.setSelected(check.isSelected());
      if (!field.isEditorBased()) {
        field.setInput(input.getText());
      }
    }

    private void maybeShowPopup(MouseEvent e) {
      if (e.isPopupTrigger() && popup.getComponentCount() > 0) {
        popup.show(e.getComponent(), e.getX(), e.getY());
      }
    }

    private void buildKindMenu() {
      for (final ValueKind kind : field.getApplicableKinds()) {
        if (kind == ValueKind.RESREF) {
          final JMenu sub = new JMenu(kind.getLabel());
          for (final String type : Profile.getAvailableResourceTypes()) {
            final JMenuItem mi = new JMenuItem(type);
            mi.addActionListener(e -> chooseKind(ValueKind.RESREF, type));
            sub.add(mi);
          }
          popup.add(sub);
        } else {
          final JMenuItem mi = new JMenuItem(kind.getLabel());
          mi.addActionListener(e -> chooseKind(kind, null));
          popup.add(mi);
        }
      }
    }

    private void chooseKind(ValueKind kind, String resType) {
      field.setKind(kind);
      field.setResType(resType);
      refresh();
    }
  }
}
