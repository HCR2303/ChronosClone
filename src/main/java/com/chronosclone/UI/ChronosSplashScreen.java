package com.chronosclone.UI;

import javax.swing.*;
import java.awt.*;

/**
 * Pantalla de bienvenida (Splash Screen) de ChronosClone.
 * Muestra el logotipo corporativo brevemente antes de iniciar el menú principal.
 */
public class ChronosSplashScreen extends JWindow {

    public ChronosSplashScreen() {

        // Definir las dimensiones de la ventana (ajusta según las proporciones reales de tu logo)
        int ancho = 500;
        int alto = 300;
        setSize(ancho, alto);
        setLocationRelativeTo(null); // Centrar exactamente en la pantalla

        // Intentar cargar el logotipo representativo
        try {
            // Asegúrate de que la ruta coincida con la ubicación de tu imagen en tu carpeta resources
            ImageIcon logoOriginal = new ImageIcon(getClass().getResource("/img/LogoRepresentativo.png"));

            // Escalar la imagen suavemente para que encaje en la ventana
            Image imagenEscalada = logoOriginal.getImage().getScaledInstance(ancho, alto, Image.SCALE_SMOOTH);
            JLabel lblLogo = new JLabel(new ImageIcon(imagenEscalada));

            // (Opcional) Un borde sutil comercial para enmarcar la imagen
            lblLogo.setBorder(BorderFactory.createLineBorder(new Color(40, 167, 69), 2));

            add(lblLogo, BorderLayout.CENTER);

        } catch (Exception e) {
            System.out.println("[CHRONOS_CLONE] No se pudo cargar el logo.");

            // Respaldo en caso de que la ruta de la imagen falle
            JLabel textoRespaldo = new JLabel("Cargando ChronosClone...", SwingConstants.CENTER);
            textoRespaldo.setFont(new Font("Segoe UI", Font.BOLD, 24));
            textoRespaldo.setOpaque(true);
            textoRespaldo.setBackground(new Color(30, 30, 30));
            textoRespaldo.setForeground(new Color(40, 167, 69));
            add(textoRespaldo, BorderLayout.CENTER);
        }
    }
}