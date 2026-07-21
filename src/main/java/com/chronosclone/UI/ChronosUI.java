package com.chronosclone.UI;

import com.chronosclone.service.BackupListener;
import com.chronosclone.service.BackupService;
import com.chronosclone.service.RestoreService;

import javax.swing.*;
import java.awt.*;
import java.nio.charset.StandardCharsets;

/**
 * Interfaz Gráfica Principal de ChronosClone.
 * Gestiona la interacción con el usuario en intervenciones manuales y despliega
 * el progreso del motor de respaldos mediante un hilo en segundo plano (Patrón Observer).
 */
public class ChronosUI extends JFrame implements BackupListener {

    private JTextField txtRutaDestino;
    private JButton btnEjecutar;
    private JButton btnCancelar; // El "Botón de Pánico" rojo (Siempre activo de forma interactiva)
    private JButton btnVolverMenu;
    private JProgressBar barraProgreso;
    private JLabel lblEstado;
    private JTextArea txtConsolaLogs;

    // Referencia al motor en ejecución para poder enviarle la señal de cancelación
    private BackupService motorBackupActivo;

    public ChronosUI(boolean modoRestauracion) {
        // Configuración maestra de la ventana principal

        setTitle(modoRestauracion ? "ChronosClone - Restauración" : "ChronosClone - Creación de Imagen");
        setSize(820, 500); // 820px para evitar recortes por escalado DPI en Windows
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLocationRelativeTo(null);
        setLayout(new BorderLayout(15, 15));

        // =========================================================================
        // PANEL SUPERIOR: Controles Inteligentes (Se adaptan según el modo)
        // =========================================================================
        JPanel panelControles = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 10));

        txtRutaDestino = new JTextField(7);

        btnEjecutar = new JButton(modoRestauracion ? "Iniciar Restauración" : "Copia de Seguridad");
        btnEjecutar.setBackground(new Color(102, 250, 193));
        btnEjecutar.setForeground(new Color(0, 0, 0));

        btnCancelar = new JButton("DETENER");
        btnCancelar.setBackground(new Color(220, 53, 69)); // Rojo de alerta
        btnCancelar.setForeground(Color.WHITE);
        btnCancelar.setEnabled(true);

        if (modoRestauracion) {
            panelControles.add(new JLabel("Buscar respaldo en unidad:"));
        } else {
            panelControles.add(new JLabel("Unidad Destino:"));
        }

        panelControles.add(txtRutaDestino);
        panelControles.add(btnEjecutar);
        panelControles.add(btnCancelar);

        add(panelControles, BorderLayout.NORTH);

        // =========================================================================
        // PANEL CENTRAL: Visor de Registros Formal
        // =========================================================================
        txtConsolaLogs = new JTextArea();
        txtConsolaLogs.setEditable(false);
        txtConsolaLogs.setBackground(Color.BLACK);
        txtConsolaLogs.setForeground(new Color(0, 255, 0));
        txtConsolaLogs.setFont(new Font("Consolas", Font.PLAIN, 12));
        add(new JScrollPane(txtConsolaLogs), BorderLayout.CENTER);

        // =========================================================================
        // PANEL INFERIOR: Barra de estado y Botón de Retorno seguro
        // =========================================================================
        JPanel panelEstado = new JPanel(new BorderLayout(10, 10));
        lblEstado = new JLabel("Estado: Esperando...");
        barraProgreso = new JProgressBar();

        btnVolverMenu = new JButton("Menú Principal");

        panelEstado.add(lblEstado, BorderLayout.WEST);
        panelEstado.add(barraProgreso, BorderLayout.CENTER);
        panelEstado.add(btnVolverMenu, BorderLayout.EAST); // Jamás se desalineará ni recortará
        add(panelEstado, BorderLayout.SOUTH);

        // =========================================================================
        // EVENTOS DE BOTONES
        // =========================================================================
        btnEjecutar.addActionListener(e -> validarYEjecutarMotor(modoRestauracion));

        // Protocolo de Cancelación con Validación de Estado Activo
        btnCancelar.addActionListener(e -> {
            // Regla de negocio 1: Si es restauración, la deshabilitamos por seguridad del OS
            if (modoRestauracion) {
                JOptionPane.showMessageDialog(this,
                        "Por motivos de seguridad, no se puede cancelar una restauración Bare Metal una vez iniciada.\nInterrumpir este proceso dañaría el Sistema Operativo.",
                        "Operación No Permitida", JOptionPane.ERROR_MESSAGE);
                return;
            }

            // Regla de negocio 2: Si no hay ninguna tarea ejecutándose en este momento
            if (motorBackupActivo == null) {
                JOptionPane.showMessageDialog(this,
                        "No hay ninguna operación de copia de seguridad activa en este momento para cancelar.",
                        "Aviso del Sistema", JOptionPane.INFORMATION_MESSAGE);
                return;
            }

            // Regla de negocio 3: Si efectivamente hay una copia activa, procedemos con la confirmación de pánico
            int confirmacion = JOptionPane.showConfirmDialog(this,
                    "¿Desea CANCELAR el proceso de copia de seguridad en curso?",
                    "Confirmar Cancelación", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);

            if (confirmacion == JOptionPane.YES_OPTION) {
                motorBackupActivo.cancelarBackupManual();
                onLogReceived("[CHRONOS_CLONE] Operación cancelada manualmente por el usuario.");
            }
        });

        // Navegación hacia atrás
        btnVolverMenu.addActionListener(e -> {
            this.dispose();
            new ChronosMainMenu().setVisible(true);
        });
    }

    private void validarYEjecutarMotor(boolean modoRestauracion) {
        String ruta = txtRutaDestino.getText().trim();
        int retencion = modoRestauracion ? 0 : 1;

        if (ruta.isEmpty() || !ruta.contains(":\\")) {
            JOptionPane.showMessageDialog(this,
                    "Por favor, ingrese una letra de unidad válida (Ejemplo: B:\\).",
                    "Error de Validación",
                    JOptionPane.ERROR_MESSAGE);
            return;
        }

        btnEjecutar.setEnabled(false);
        txtRutaDestino.setEnabled(false);

        barraProgreso.setIndeterminate(true);
        lblEstado.setText("Estado: Ejecutando motor de datos...");
        txtConsolaLogs.setText("==================================================\n");

        if (modoRestauracion) {
            txtConsolaLogs.append("Creando BackUp en: " + ruta + "\n");
        } else {
            txtConsolaLogs.append("Crando BackUp's en: " + ruta + " | Límite de copias: " + retencion + "\n");
        }

        txtConsolaLogs.append("==================================================\n");

        ejecutarProcesoAsync(ruta, retencion, modoRestauracion);
    }

    private void ejecutarProcesoAsync(String ruta, int retencion, boolean modoRestauracion) {
        btnEjecutar.setEnabled(false);
        txtRutaDestino.setEnabled(false);
        barraProgreso.setIndeterminate(true);
        lblEstado.setText("Estado: Trabajando en segundo plano...");

        // Lanzamos el hilo secundario para evitar congelar la pantalla visual
        Thread worker = new Thread(() -> {
            try {
                if (modoRestauracion) {
                    onLogReceived("[CHRONOS_CLONE] Iniciando BackUp...");

                    // Recolección interactiva de datos mediante ventanas emergentes
                    String versionId = JOptionPane.showInputDialog(this, "Escriba el Identificador de Versión (Ej: 03/06/2026-09:00):");
                    if (versionId == null || versionId.trim().isEmpty()) {
                        onLogReceived("[CHRONOS_CLONE] Operación cancelada: Falta de identificador.");
                        reactivarInterfaz(); // Reactivamos porque se abortó antes de invocar el motor
                        return;
                    }

                    String machineName = JOptionPane.showInputDialog(this, "Escriba el nombre exacto de la computadora:");
                    if (machineName == null || machineName.trim().isEmpty()) {
                        onLogReceived("[CHRONOS_CLONE] Operación cancelada: Falta de PC Name.");
                        reactivarInterfaz(); // Reactivamos porque se abortó antes de invocar el motor
                        return;
                    }

                    // Barrera crítica de seguridad antes del formateo
                    int confirmacionFinal = JOptionPane.showConfirmDialog(this,
                            "¡ADVERTENCIA CRÍTICA!\nSe FORMATEARÁ el disco duro principal de esta PC.\n¿Desea proceder?",
                            "Confirmar Restauración", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);

                    if (confirmacionFinal == JOptionPane.YES_OPTION) {
                        RestoreService motorRestauracion = new RestoreService();
                        motorRestauracion.ejecutarRestauracion(versionId, machineName, ruta, ChronosUI.this);
                    } else {
                        onLogReceived("[CHRONOS_CLONE] Restauración abortada. Sistema sin cambios.");
                    }

                    // La restauración sí la reactivamos aquí manualmente porque es un proceso cerrado
                    reactivarInterfaz();

                } else {
                    onLogReceived("[CHRONOS_CLONE] Iniciando BackUp...");

                    motorBackupActivo = new BackupService(ruta);
                    motorBackupActivo.iniciarBackup(retencion, ChronosUI.this);

                }
            } catch (Exception ex) {
                onErrorReceived("Fallo crítico en ChronosClone: " + ex.getMessage());
                reactivarInterfaz();
            }
        });

        worker.start();
    }

    private void reactivarInterfaz() {
        SwingUtilities.invokeLater(() -> {
            btnEjecutar.setEnabled(true);
            txtRutaDestino.setEnabled(true);
            if (barraProgreso.isIndeterminate()) {
                barraProgreso.setIndeterminate(false);
            }
            lblEstado.setText("Estado: Finalizado / En Espera");
            motorBackupActivo = null; // Al volver a null, el botón de cancelar sabrá automáticamente que no hay trabajo activo
        });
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
            txtConsolaLogs.append("[ERROR OS] " + lineaLimpia + "\n");
            txtConsolaLogs.setCaretPosition(txtConsolaLogs.getDocument().getLength());
        });
    }

    @Override
    public void onBackupComplete() {
        // Este método será invocado por BackupService cuando wbengine termine o sea cancelado
        onLogReceived("[CHRONOS_CLONE] Finalizó la copia de seguridad.");
        reactivarInterfaz();
    }
}