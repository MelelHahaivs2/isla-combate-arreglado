package com.melhaivs.islacombate;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import net.fabricmc.loader.api.FabricLoader;

/** Se lee de config/isla-combate.properties (se crea con los valores por defecto la primera vez). */
public final class IslaCombateConfig {
    public static boolean reemplazarIaVieja = true; // apaga IslaMobAI.normal de Colossal (salto/planeo/picado viejos)
    static boolean planeo = true;        // planear con elitros y picar
    static boolean saltoCorto = true;    // salto corto a 5..10 bloques (el de la IA vieja)
    static boolean onda = true;          // onda de choque al aterrizar del picado (8 de dano a 4 bloques)
    static boolean espada = true;        // cambiar a espada al ir a golpear
    static boolean objetivo = true;      // fijar al jugador mas cercano como objetivo
    static boolean movimiento = true;    // giro rapido y recalculo de ruta frecuente
    static boolean densidad = true;      // mazo de los Naufragos con Densidad V

    static boolean brilloOleada = true;  // los mobs de oleada (tag chev_isla_oleada) brillan

    static double radio = 48.0;          // alcance para buscar jugador
    static double radioOleada = 256.0;   // alcance de los mobs de oleada: siempre van a por el jugador
    static double followRangeOleada = 128.0; // follow_range de los mobs de oleada
    static double followRange = 64.0;    // atributo follow_range
    static double velocidadExtra = 0.15; // +15 % de velocidad
    static double distEspada = 4.0;      // a cuantos bloques saca la espada
    static double distVolver = 8.0;      // a cuantos bloques vuelve a su arma
    static double planeoMin = 10.0;      // distancia horizontal minima para despegar
    static double planeoMax = 40.0;      // distancia horizontal maxima para despegar
    static int enfriamiento = 100;       // ticks entre un planeo y el siguiente

    private IslaCombateConfig() {}

    static void cargar() {
        Path ruta = FabricLoader.getInstance().getConfigDir().resolve("isla-combate.properties");
        Properties p = new Properties();
        if (Files.exists(ruta)) {
            try (InputStream in = Files.newInputStream(ruta)) {
                p.load(in);
            } catch (IOException ex) {
                System.err.println("[isla_combate] No pude leer " + ruta + ": " + ex.getMessage());
            }
        }
        reemplazarIaVieja = bool(p, "reemplazar_ia_vieja", reemplazarIaVieja);
        planeo = bool(p, "planeo", planeo);
        saltoCorto = bool(p, "salto_corto", saltoCorto);
        onda = bool(p, "onda", onda);
        espada = bool(p, "espada", espada);
        objetivo = bool(p, "objetivo", objetivo);
        movimiento = bool(p, "movimiento", movimiento);
        densidad = bool(p, "densidad", densidad);
        brilloOleada = bool(p, "brillo_oleada", brilloOleada);
        radio = num(p, "radio", radio);
        radioOleada = num(p, "radio_oleada", radioOleada);
        followRangeOleada = num(p, "follow_range_oleada", followRangeOleada);
        followRange = num(p, "follow_range", followRange);
        velocidadExtra = num(p, "velocidad_extra", velocidadExtra);
        distEspada = num(p, "distancia_espada", distEspada);
        distVolver = num(p, "distancia_volver", distVolver);
        planeoMin = num(p, "planeo_min", planeoMin);
        planeoMax = num(p, "planeo_max", planeoMax);
        enfriamiento = (int) num(p, "enfriamiento_planeo", enfriamiento);

        Properties salida = new Properties();
        salida.setProperty("reemplazar_ia_vieja", String.valueOf(reemplazarIaVieja));
        salida.setProperty("planeo", String.valueOf(planeo));
        salida.setProperty("salto_corto", String.valueOf(saltoCorto));
        salida.setProperty("onda", String.valueOf(onda));
        salida.setProperty("espada", String.valueOf(espada));
        salida.setProperty("objetivo", String.valueOf(objetivo));
        salida.setProperty("movimiento", String.valueOf(movimiento));
        salida.setProperty("densidad", String.valueOf(densidad));
        salida.setProperty("brillo_oleada", String.valueOf(brilloOleada));
        salida.setProperty("radio", String.valueOf(radio));
        salida.setProperty("radio_oleada", String.valueOf(radioOleada));
        salida.setProperty("follow_range_oleada", String.valueOf(followRangeOleada));
        salida.setProperty("follow_range", String.valueOf(followRange));
        salida.setProperty("velocidad_extra", String.valueOf(velocidadExtra));
        salida.setProperty("distancia_espada", String.valueOf(distEspada));
        salida.setProperty("distancia_volver", String.valueOf(distVolver));
        salida.setProperty("planeo_min", String.valueOf(planeoMin));
        salida.setProperty("planeo_max", String.valueOf(planeoMax));
        salida.setProperty("enfriamiento_planeo", String.valueOf(enfriamiento));
        try (OutputStream out = Files.newOutputStream(ruta)) {
            salida.store(out, "Isla Combate - enemigos con tag chev_isla_mob. Cambia los valores y reinicia.");
        } catch (IOException ex) {
            System.err.println("[isla_combate] No pude guardar " + ruta + ": " + ex.getMessage());
        }
    }

    private static boolean bool(Properties p, String clave, boolean def) {
        String v = p.getProperty(clave);
        return v == null ? def : Boolean.parseBoolean(v.trim());
    }

    private static double num(Properties p, String clave, double def) {
        String v = p.getProperty(clave);
        if (v == null) {
            return def;
        }
        try {
            return Double.parseDouble(v.trim());
        } catch (NumberFormatException ex) {
            return def;
        }
    }
}
