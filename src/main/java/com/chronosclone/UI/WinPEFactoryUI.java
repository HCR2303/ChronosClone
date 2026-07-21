package com.chronosclone.UI;

import com.chronosclone.service.BackupListener;
import com.chronosclone.service.RescueMediaService;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.nio.charset.StandardCharsets;

/**
 * Interfaz dedicada exclusivamente a la compilación del núcleo boot.wim.
 * Ejecuta el proceso DISM en segundo plano.
 */
public class WinPEFactoryUI extends JDialog implements BackupListener {

    private JTextArea txtConsolaLogs;
    private JProgressBar barraProgreso;
    private JLabel lblEstado;
    private JButton btnIniciar;

    public WinPEFactoryUI(JFrame parent) {

        super(parent, "Entorno de Inicio de Windows", true);

        setSize(700, 450);
        setLocationRelativeTo(parent);
        setLayout(new BorderLayout(15, 15));

        // Panel Superior
        JPanel panelTop = new JPanel(new FlowLayout(FlowLayout.LEFT));
        panelTop.setBorder(new EmptyBorder(10, 20, 0, 20));

        JLabel lblInfo = new JLabel("<html>Este proceso extrae y crea un entorno de recuperación para este sistema<br><b>Nota:</b> Puede tardar varios minutos dependiendo del hardware.</html>");
        lblInfo.setFont(new Font("Segoe UI", Font.PLAIN, 13));

        btnIniciar = new JButton("Crear Entorno");
        btnIniciar.setFont(new Font("Segoe UI", Font.BOLD, 13));
        btnIniciar.setFocusPainted(false);

        panelTop.add(lblInfo);
        panelTop.add(btnIniciar);
        add(panelTop, BorderLayout.NORTH);

        // Panel Central (Consola)
        txtConsolaLogs = new JTextArea();
        txtConsolaLogs.setEditable(false);
        txtConsolaLogs.setBackground(new Color(30, 30, 30));
        txtConsolaLogs.setForeground(new Color(0, 255, 0));
        txtConsolaLogs.setFont(new Font("Consolas", Font.PLAIN, 13));

        JScrollPane scroll = new JScrollPane(txtConsolaLogs);
        scroll.setBorder(new EmptyBorder(0, 20, 0, 20));
        add(scroll, BorderLayout.CENTER);

        // Panel Inferior
        JPanel panelEstado = new JPanel(new BorderLayout(10, 10));
        panelEstado.setBorder(new EmptyBorder(10, 20, 15, 20));

        lblEstado = new JLabel("Estado: Esperando orden...");
        barraProgreso = new JProgressBar();

        panelEstado.add(lblEstado, BorderLayout.WEST);
        panelEstado.add(barraProgreso, BorderLayout.CENTER);
        add(panelEstado, BorderLayout.SOUTH);

        // Evento de ejecución
        btnIniciar.addActionListener(e -> ejecutarFabrica());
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

                // Evaluamos el resultado real del backend
                boolean exito = motorUSB.fabricarEntornoWinPE(WinPEFactoryUI.this);

                SwingUtilities.invokeLater(() -> {
                    barraProgreso.setIndeterminate(false);

                    if (exito) {
                        barraProgreso.setValue(100);
                        lblEstado.setText("Estado: Fabricación completada con éxito.");
                    } else {
                        lblEstado.setText("Estado: Error crítico durante la compilación.");
                        lblEstado.setForeground(new Color(220, 53, 69)); // Letra roja
                    }

                    // Mutación de botón (aplica para éxito o fracaso)
                    btnIniciar.setText("Cerrar");
                    for (var al : btnIniciar.getActionListeners()) {
                        btnIniciar.removeActionListener(al);
                    }
                    btnIniciar.addActionListener(ev -> dispose());
                    btnIniciar.setEnabled(true);
                });

            } catch (Exception ex) {
                // Este catch atrapa errores imprevistos fuera de DISM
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
        String lineaLimpia = new String(linea.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
        SwingUtilities.invokeLater(() -> {
            txtConsolaLogs.append(lineaLimpia + "\n");
            txtConsolaLogs.setCaretPosition(txtConsolaLogs.getDocument().getLength());
        });
    }

    @Override
    public void onErrorReceived(String error) {



        String lineaLimpia = new String(error.getBytes(StandardCharsets.ISO_8859_1), StandardCharsets.UTF_8);
        SwingUtilities.invokeLater(() -> {
            txtConsolaLogs.append("[ERROR DISM] " + lineaLimpia + "\n");
            txtConsolaLogs.setCaretPosition(txtConsolaLogs.getDocument().getLength());
        });
    }
    @Override
    public void onBackupComplete() {
        // Módulo de restauración: No requiere lógica visual tras el cierre de wbengine
    }
}