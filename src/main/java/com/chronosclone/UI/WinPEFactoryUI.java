package com.chronosclone.UI;

import com.chronosclone.service.BackupListener;
import com.chronosclone.service.RescueMediaService;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;

/**
 * Interfaz dedicada exclusivamente a la compilación del núcleo boot.wim
 * para entornos modernos (Windows 10 / 11).
 */
public class WinPEFactoryUI extends JDialog implements BackupListener {

    private JTextArea txtConsolaLogs;
    private JProgressBar barraProgreso;
    private JLabel lblEstado;
    private JButton btnIniciar;

    public WinPEFactoryUI(JFrame parent) {
        super(parent, "Fábrica de Entorno WinPE", true);
        setSize(700, 480);
        setLocationRelativeTo(parent);
        setLayout(new BorderLayout(15, 15));

        Font fuenteBase = new Font("Segoe UI", Font.PLAIN, 14);
        Font fuenteBotones = new Font("Segoe UI", Font.BOLD, 14);

        // =========================================================
        // PANEL SUPERIOR
        // =========================================================
        JPanel panelTop = new JPanel(new BorderLayout(10, 10));
        panelTop.setBorder(new EmptyBorder(15, 20, 0, 20));

        JLabel lblInfo = new JLabel("<html><b>Fábrica de Núcleo (Windows 10/11):</b> Extrae el entorno WinRE nativo e inyecta ChronosClone.</html>");
        lblInfo.setFont(fuenteBase);
        panelTop.add(lblInfo, BorderLayout.CENTER);

        btnIniciar = new JButton("Fabricar Entorno");
        btnIniciar.setFont(fuenteBotones);
        btnIniciar.setBackground(new Color(0, 123, 255));
        btnIniciar.setForeground(Color.WHITE);
        btnIniciar.setFocusPainted(false);
        btnIniciar.addActionListener(e -> ejecutarFabrica());

        panelTop.add(btnIniciar, BorderLayout.EAST);
        add(panelTop, BorderLayout.NORTH);

        // =========================================================
        // PANEL CENTRAL (Consola Limpia)
        // =========================================================
        txtConsolaLogs = new JTextArea();
        txtConsolaLogs.setEditable(false);
        txtConsolaLogs.setBackground(new Color(30, 30, 30));
        txtConsolaLogs.setForeground(new Color(0, 255, 0));
        txtConsolaLogs.setFont(new Font("Consolas", Font.PLAIN, 13));
        txtConsolaLogs.setBorder(new EmptyBorder(10, 10, 10, 10));

        JScrollPane scrollConsola = new JScrollPane(txtConsolaLogs);
        scrollConsola.setBorder(new EmptyBorder(0, 20, 0, 20));
        add(scrollConsola, BorderLayout.CENTER);

        // =========================================================
        // PANEL INFERIOR (Estado y Progreso)
        // =========================================================
        JPanel panelEstado = new JPanel(new BorderLayout(10, 10));
        panelEstado.setBorder(new EmptyBorder(10, 20, 15, 20));

        lblEstado = new JLabel("Estado: Esperando orden...");
        lblEstado.setFont(fuenteBase);

        barraProgreso = new JProgressBar();
        barraProgreso.setIndeterminate(false);

        panelEstado.add(lblEstado, BorderLayout.WEST);
        panelEstado.add(barraProgreso, BorderLayout.CENTER);
        add(panelEstado, BorderLayout.SOUTH);
    }

    private void ejecutarFabrica() {
        btnIniciar.setEnabled(false);
        barraProgreso.setIndeterminate(true);
        lblEstado.setText("Estado: Compilando núcleo WIM...");
        txtConsolaLogs.setText("==================================================\n");
        txtConsolaLogs.append("Iniciando compilador DISM...\n");
        txtConsolaLogs.append("==================================================\n");

        Thread worker = new Thread(() -> {
            try {
                RescueMediaService motorUSB = new RescueMediaService();
                boolean exito = motorUSB.fabricarEntornoWinPE(WinPEFactoryUI.this);

                SwingUtilities.invokeLater(() -> {
                    barraProgreso.setIndeterminate(false);

                    if (exito) {
                        barraProgreso.setValue(100);
                        lblEstado.setText("Estado: Fabricación completada con éxito.");
                    } else {
                        lblEstado.setText("Estado: Error crítico durante la compilación.");
                        lblEstado.setForeground(new Color(220, 53, 69));
                    }

                    btnIniciar.setText("Cerrar");
                    for (var al : btnIniciar.getActionListeners()) {
                        btnIniciar.removeActionListener(al);
                    }
                    btnIniciar.addActionListener(ev -> dispose());
                    btnIniciar.setEnabled(true);
                });

            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    barraProgreso.setIndeterminate(false);
                    lblEstado.setText("Estado: Error inesperado del sistema.");
                    onErrorReceived(ex.getMessage());
                    btnIniciar.setEnabled(true);
                });
            }
        });
        worker.start();
    }

    @Override
    public void onLogReceived(String linea) {
        SwingUtilities.invokeLater(() -> {
            txtConsolaLogs.append(linea + "\n");
            txtConsolaLogs.setCaretPosition(txtConsolaLogs.getDocument().getLength());
        });
    }

    @Override
    public void onErrorReceived(String error) {
        SwingUtilities.invokeLater(() -> {
            txtConsolaLogs.append("[ERROR DISM] " + error + "\n");
            txtConsolaLogs.setCaretPosition(txtConsolaLogs.getDocument().getLength());
        });
    }

    @Override
    public void onBackupComplete() {}
}