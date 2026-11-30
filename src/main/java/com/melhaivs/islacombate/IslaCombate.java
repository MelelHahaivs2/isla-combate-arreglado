package com.melhaivs.islacombate;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Comportamiento de combate de los enemigos de la Isla de Charybdis (todo mob con tag "chev_isla_mob").
 *
 * Sustituye la IA vieja de Colossal (IslaMobAI.normal, apagada por IslaMobAIMixin; el Capitan conserva la suya):
 *  - Objetivo: cada 10 ticks se les fija como objetivo al jugador mas cercano (radio configurable). Los mobs de
 *    oleada (tag chev_isla_oleada) tienen un alcance mucho mayor (radio_oleada, 256) y follow_range 128: siempre
 *    van a por el jugador. Ademas brillan (Glowing).
 *  - Movimiento: giran rapido hacia el objetivo y recalculan la ruta a menudo; el ajuste unico de atributos
 *    (follow_range, step_height, velocidad +15 %) se aplica una vez por mob.
 *  - Salto corto (5..10 bloques), igual que la IA vieja.
 *  - Planeo real: con elitros, desde el suelo saltan hacia ti, planean (flag de planeo de la entidad) y terminan en
 *    picado (sin planeo, para que el mazo con Densidad V haga el golpe aplastante). Al aterrizar del picado
 *    hay la misma onda de choque que tenia la IA vieja (8 de dano a 4 bloques).
 *  - Espada: si pisan suelo y estas a <= 4 bloques cambian a una espada (segun su casco); vuelven al arma original
 *    a > 8 bloques o si saltan.
 *
 * Los cambios de objetos y atributos se hacen con comandos por UUID (mismo metodo que usa Colossal).
 * Lo que no esta confirmado en el jar compilado de Colossal (poner el flag de planeo, silenciar la salida de los
 * comandos) se resuelve por reflexion con alternativa, asi no rompe la compilacion ni el arranque.
 */
public final class IslaCombate implements ModInitializer {
    public static final String TAG = "chev_isla_mob";
    private static final String T_AJUSTADO = "chev_isla_combate";
    private static final String T_ESPADA = "chev_isla_espada";
    private static final String T_CAPITAN = "chev_isla_capitan";
    private static final String T_OLEADA = "chev_isla_oleada";

    private static final int FLAG_PLANEO = 7; // Entity.FLAG_FALL_FLYING
    private static final String T_ISLA = "chev_isla";   // tag del marcador (faro) de la isla
    // caja de la isla respecto al marcador (igual que IslaZona): X -39..40, Z -43..40
    private static final double ISLA_X0 = -39, ISLA_X1 = 40, ISLA_Z0 = -43, ISLA_Z1 = 40;
    private static final double ISLA_MARGEN = 4.0;      // el planeo se mantiene este margen dentro de la caja
    private static final double ALTURA_ATAQUE = 7.0;    // altura sobre el jugador a la que planean antes de picar
    private static final int MAX_PLANEO = 70;           // ticks maximos de planeo

    private static final String MAZO = "minecraft:mace[minecraft:enchantments={\"minecraft:density\":5}]";
    private static final String TRIDENTE_CAPITAN = "minecraft:trident[minecraft:enchantments={\"minecraft:riptide\":3}]";

    private static final Method SET_FLAG = buscarSetFlag();
    private static final Method SUPRIMIR = buscarSuprimir();

    private enum Fase { NINGUNA, SALTO, SUBIENDO, PLANEANDO, PICADO }

    private static final class Estado {
        boolean espada;
        boolean elytra;
        boolean capitan;
        boolean oleada;
        Fase fase = Fase.NINGUNA;
        int ticksFase;
        int enfria;
        int aire;
        long edad;
        long visto;
        // zona permitida del planeo (centro del faro de la isla, o el punto de despegue si no hay faro)
        double minX, maxX, minZ, maxZ;
        double minDh;
    }

    private static final Map<UUID, Estado> ESTADOS = new HashMap<>();
    private static long tick = 0;

    @Override
    public void onInitialize() {
        IslaCombateConfig.cargar();
        System.out.println("[isla_combate] planeo: " + (SET_FLAG != null ? "flag de la entidad (reflexion)" : "NBT FallFlying (alternativa)")
                + " | salida de comandos silenciada: " + (SUPRIMIR != null ? "si" : "no")
                + " | IA vieja de Colossal reemplazada: " + IslaCombateConfig.reemplazarIaVieja);
        ServerTickEvents.END_SERVER_TICK.register(IslaCombate::alTick);
    }

    // ------------------------------------------------------------------ reflexion (nombres no confirmados)

    private static Method buscarSetFlag() {
        try {
            Method m = Entity.class.getDeclaredMethod("setSharedFlag", int.class, boolean.class);
            m.setAccessible(true);
            return m;
        } catch (ReflectiveOperationException | RuntimeException ex) {
            return null;
        }
    }

    private static Method buscarSuprimir() {
        try {
            return CommandSourceStack.class.getMethod("withSuppressedOutput");
        } catch (ReflectiveOperationException | RuntimeException ex) {
            return null;
        }
    }

    /** Pone o quita el planeo (el mismo flag que usa un jugador al planear). */
    private static void planear(MinecraftServer server, Mob m, boolean activo) {
        if (SET_FLAG != null) {
            try {
                SET_FLAG.invoke(m, FLAG_PLANEO, activo);
                return;
            } catch (ReflectiveOperationException | RuntimeException ex) {
                // se prueba la alternativa
            }
        }
        cmd(server, "data merge entity " + m.getUUID() + " {FallFlying:" + (activo ? "1b" : "0b") + "}");
    }

    // ------------------------------------------------------------------ tick

    private static void alTick(MinecraftServer server) {
        tick++;
        List<ServerPlayer> jugadores = server.getPlayerList().getPlayers();
        if (jugadores.isEmpty()) {
            return;
        }
        Set<UUID> vistos = new HashSet<>();
        double r = Math.max(IslaCombateConfig.radio, IslaCombateConfig.radioOleada);
        for (ServerPlayer p : jugadores) {
            if (!valido(p)) {
                continue;
            }
            ServerLevel nivel = p.level();
            AABB caja = new AABB(p.getX() - r, p.getY() - r, p.getZ() - r, p.getX() + r, p.getY() + r, p.getZ() + r);
            List<Mob> mobs = nivel.getEntitiesOfClass(Mob.class, caja, m -> m.isAlive() && m.entityTags().contains(TAG));
            for (Mob m : mobs) {
                if (vistos.add(m.getUUID())) {
                    procesar(server, m, jugadores);
                }
            }
        }
        if (tick % 600 == 0) {
            ESTADOS.values().removeIf(est -> tick - est.visto > 600);
        }
    }

    private static boolean valido(ServerPlayer p) {
        return p.isAlive() && !p.isCreative() && !p.isSpectator();
    }

    private static ServerPlayer masCercano(Mob m, List<ServerPlayer> jugadores, boolean oleada) {
        ServerPlayer mejor = null;
        double lim = oleada ? IslaCombateConfig.radioOleada : IslaCombateConfig.radio;
        double mejorD = lim * lim;
        for (ServerPlayer p : jugadores) {
            if (!valido(p) || p.level() != m.level()) {
                continue;
            }
            double d = m.distanceToSqr(p);
            if (d < mejorD) {
                mejorD = d;
                mejor = p;
            }
        }
        return mejor;
    }

    private static void procesar(MinecraftServer server, Mob m, List<ServerPlayer> jugadores) {
        UUID id = m.getUUID();
        Estado e = ESTADOS.get(id);
        if (e == null) {
            e = new Estado();
            e.espada = m.entityTags().contains(T_ESPADA);
            e.capitan = m.entityTags().contains(T_CAPITAN);
            e.oleada = m.entityTags().contains(T_OLEADA);
            e.elytra = m.getItemBySlot(EquipmentSlot.CHEST).is(Items.ELYTRA);
            ESTADOS.put(id, e);
            if (!m.entityTags().contains(T_AJUSTADO)) {
                ajustar(server, m, e.oleada);
            }
        }
        e.visto = tick;
        e.edad++;

        ServerPlayer objetivo = masCercano(m, jugadores, e.oleada);
        if (objetivo == null) {
            terminarPlaneo(server, m, e);
            return;
        }

        boolean suelo = m.onGround();
        e.aire = suelo ? 0 : e.aire + 1;
        double dx = objetivo.getX() - m.getX();
        double dz = objetivo.getZ() - m.getZ();
        double dh = Math.sqrt(dx * dx + dz * dz);
        double d2 = m.distanceToSqr(objetivo);

        if (IslaCombateConfig.objetivo && e.edad % 10 == 1 && m.getTarget() != objetivo) {
            m.setTarget(objetivo);
        }
        if (!e.capitan && ((IslaCombateConfig.planeo && e.elytra) || IslaCombateConfig.saltoCorto)) {
            saltos(server, m, e, jugadores, objetivo, suelo, dx, dz, dh);
        }
        if (IslaCombateConfig.espada) {
            arma(server, m, e, suelo, d2);
        }
        if (IslaCombateConfig.movimiento && e.fase == Fase.NINGUNA) {
            m.getLookControl().setLookAt(objetivo, 40.0F, 40.0F);
            if (suelo && e.edad % 6 == 0 && d2 > 6.25) {
                m.getNavigation().moveTo(objetivo, 1.15);
            }
        }
    }

    // ------------------------------------------------------------------ ajuste unico

    private static void ajustar(MinecraftServer server, Mob m, boolean oleada) {
        String u = m.getUUID().toString();
        cmd(server, "tag " + u + " add " + T_AJUSTADO);
        cmd(server, "attribute " + u + " minecraft:follow_range base set "
                + (oleada ? IslaCombateConfig.followRangeOleada : IslaCombateConfig.followRange));
        if (oleada && IslaCombateConfig.brilloOleada) {
            cmd(server, "data merge entity " + u + " {Glowing:1b}");
        }
        cmd(server, "attribute " + u + " minecraft:step_height base set 1.0");
        cmd(server, "attribute " + u + " minecraft:movement_speed modifier add charybdis_evento:agresivo "
                + IslaCombateConfig.velocidadExtra + " add_multiplied_base");
        if (IslaCombateConfig.densidad) {
            cmd(server, "execute as " + u + " if entity @s[type=minecraft:zombie,tag=!" + T_CAPITAN
                    + "] run item replace entity @s weapon.mainhand with " + MAZO);
        }
        cmd(server, "execute as " + u + " if items entity @s armor.chest minecraft:elytra run item replace entity @s armor.chest with minecraft:elytra[minecraft:unbreakable={}]");
    }

    // ------------------------------------------------------------------ arma

    private static void arma(MinecraftServer server, Mob m, Estado e, boolean suelo, double d2) {
        if (!e.espada) {
            double d = IslaCombateConfig.distEspada;
            if (suelo && e.fase == Fase.NINGUNA && d2 <= d * d) {
                ponerEspada(server, m, e);
            }
        } else {
            double d = IslaCombateConfig.distVolver;
            if (d2 > d * d || e.aire >= 6) {
                volverArma(server, m, e);
            }
        }
    }

    private static void ponerEspada(MinecraftServer server, Mob m, Estado e) {
        String u = m.getUUID().toString();
        cmd(server, "item replace entity " + u + " weapon.mainhand with minecraft:iron_sword");
        cmd(server, "execute as " + u + " if items entity @s armor.head minecraft:diamond_helmet run item replace entity @s weapon.mainhand with minecraft:diamond_sword");
        cmd(server, "execute as " + u + " if items entity @s armor.head minecraft:netherite_helmet run item replace entity @s weapon.mainhand with minecraft:netherite_sword");
        cmd(server, "tag " + u + " add " + T_ESPADA);
        e.espada = true;
    }

    private static void volverArma(MinecraftServer server, Mob m, Estado e) {
        String u = m.getUUID().toString();
        cmd(server, "execute as " + u + " if entity @s[type=minecraft:zombie,tag=!" + T_CAPITAN + "] run item replace entity @s weapon.mainhand with " + MAZO);
        cmd(server, "execute as " + u + " if entity @s[type=minecraft:zombie,tag=" + T_CAPITAN + "] run item replace entity @s weapon.mainhand with " + TRIDENTE_CAPITAN);
        cmd(server, "execute as " + u + " if entity @s[type=minecraft:bogged] run item replace entity @s weapon.mainhand with minecraft:bow");
        cmd(server, "execute as " + u + " if entity @s[type=minecraft:drowned] run item replace entity @s weapon.mainhand with minecraft:trident");
        cmd(server, "tag " + u + " remove " + T_ESPADA);
        e.espada = false;
    }

    // ------------------------------------------------------------------ saltos, planeo y picado

    private static void saltos(MinecraftServer server, Mob m, Estado e, List<ServerPlayer> jugadores,
            ServerPlayer objetivo, boolean suelo, double dx, double dz, double dh) {
        switch (e.fase) {
            case NINGUNA -> {
                if (e.enfria > 0) {
                    e.enfria--;
                    return;
                }
                if (!suelo || e.espada || dh < 0.001) {
                    return;
                }
                double nx = dx / dh;
                double nz = dz / dh;
                if (IslaCombateConfig.planeo && e.elytra && dh >= IslaCombateConfig.planeoMin && dh <= IslaCombateConfig.planeoMax) {
                    m.getNavigation().stop();
                    fijarZona(m, e);
                    e.minDh = dh;
                    m.setDeltaMovement(nx * 0.6, 1.0, nz * 0.6);
                    e.fase = Fase.SUBIENDO;
                    e.ticksFase = 0;
                } else if (IslaCombateConfig.saltoCorto && dh >= 5.0 && dh < IslaCombateConfig.planeoMin) {
                    m.getNavigation().stop();
                    m.setDeltaMovement(nx * 0.75, 1.05, nz * 0.75);
                    e.fase = Fase.SALTO;
                    e.ticksFase = 0;
                }
            }
            case SALTO -> {
                e.ticksFase++;
                if ((suelo && e.ticksFase > 5) || e.ticksFase > 40) {
                    terminarPlaneo(server, m, e);
                    e.enfria = 40;
                }
            }
            case SUBIENDO -> {
                e.ticksFase++;
                if (e.ticksFase >= 5 && !suelo) {
                    planear(server, m, true);
                    e.fase = Fase.PLANEANDO;
                    e.ticksFase = 0;
                } else if (e.ticksFase > 20) {
                    terminarPlaneo(server, m, e);
                }
            }
            case PLANEANDO -> {
                e.ticksFase++;
                if (suelo && e.ticksFase > 3) {
                    terminarPlaneo(server, m, e);
                    return;
                }
                double px = m.getX();
                double pz = m.getZ();
                // fuera de la zona de la isla, alejandose del jugador o demasiado tiempo: se corta el planeo
                if (px < e.minX - 6 || px > e.maxX + 6 || pz < e.minZ - 6 || pz > e.maxZ + 6
                        || e.ticksFase > MAX_PLANEO || dh > e.minDh + 4.0) {
                    terminarPlaneo(server, m, e);
                    return;
                }
                e.minDh = Math.min(e.minDh, dh);
                if (!m.isFallFlying() && e.ticksFase % 5 == 0) {
                    planear(server, m, true);
                }
                // picado: cerca del jugador y por encima de el (se corta el planeo para que cuente la caida
                // y el mazo haga el golpe aplastante); si llega bajo, termina el planeo y sigue andando
                if (dh <= 9.0) {
                    if (m.getY() > objetivo.getY() + 1.5) {
                        planear(server, m, false);
                        e.fase = Fase.PICADO;
                        e.ticksFase = 0;
                    } else {
                        terminarPlaneo(server, m, e);
                    }
                    return;
                }
                // se acerca por ARRIBA del jugador (altura de ataque) en vez de a su altura, para poder picar
                Vec3 v = m.getDeltaMovement();
                double ex = objetivo.getX() - px;
                double ey = objetivo.getY() + ALTURA_ATAQUE - m.getY();
                double ez = objetivo.getZ() - pz;
                double len = Math.max(Math.sqrt(ex * ex + ey * ey + ez * ez), 0.0001);
                double k = 1.0 / len;
                double nx = v.x + (ex * k - v.x) * 0.12;
                double ny = v.y + (ey * k - v.y) * 0.12;
                double nz = v.z + (ez * k - v.z) * 0.12;
                // correa a la isla: si en 6 ticks saldria de la caja, se empuja hacia dentro
                if (px + nx * 6 < e.minX && nx < 0.1) {
                    nx = 0.15;
                } else if (px + nx * 6 > e.maxX && nx > -0.1) {
                    nx = -0.15;
                }
                if (pz + nz * 6 < e.minZ && nz < 0.1) {
                    nz = 0.15;
                } else if (pz + nz * 6 > e.maxZ && nz > -0.1) {
                    nz = -0.15;
                }
                // tope de velocidad
                double sp = Math.sqrt(nx * nx + ny * ny + nz * nz);
                if (sp > 1.1) {
                    nx *= 1.1 / sp;
                    ny *= 1.1 / sp;
                    nz *= 1.1 / sp;
                }
                m.setDeltaMovement(nx, ny, nz);
            }
            case PICADO -> {
                e.ticksFase++;
                double n = Math.max(dh, 0.001);
                m.setDeltaMovement(dx / n * 0.35, -1.4, dz / n * 0.35);
                if (suelo && e.ticksFase > 2) {
                    if (IslaCombateConfig.onda) {
                        onda(m, jugadores);
                    }
                    terminarPlaneo(server, m, e);
                } else if (e.ticksFase > 40) {
                    terminarPlaneo(server, m, e);
                }
            }
        }
    }

    /** Fija la caja por la que puede planear: la de la isla (centro = marcador chev_isla) o, sin marcador, 40 bloques alrededor. */
    private static void fijarZona(Mob m, Estado e) {
        double cx = m.getX();
        double cz = m.getZ();
        double x0 = -40, x1 = 40, z0 = -40, z1 = 40;
        try {
            double r = 120.0;
            AABB caja = new AABB(m.getX() - r, m.getY() - r, m.getZ() - r, m.getX() + r, m.getY() + r, m.getZ() + r);
            List<Marker> faros = ((ServerLevel) m.level()).getEntitiesOfClass(Marker.class, caja, k -> k.entityTags().contains(T_ISLA));
            if (!faros.isEmpty()) {
                Marker f = faros.get(0);
                double best = Double.MAX_VALUE;
                for (Marker k : faros) {
                    double d = k.distanceToSqr(m);
                    if (d < best) {
                        best = d;
                        f = k;
                    }
                }
                cx = f.getX();
                cz = f.getZ();
                x0 = ISLA_X0;
                x1 = ISLA_X1;
                z0 = ISLA_Z0;
                z1 = ISLA_Z1;
            }
        } catch (RuntimeException ex) {
            // sin faro: caja alrededor del despegue
        }
        e.minX = cx + x0 + ISLA_MARGEN;
        e.maxX = cx + x1 - ISLA_MARGEN;
        e.minZ = cz + z0 + ISLA_MARGEN;
        e.maxZ = cz + z1 - ISLA_MARGEN;
    }

    /** Misma onda de choque que tenia IslaMobAI.onda: sonido, particulas y 8 de dano a jugadores a 4 bloques. */
    private static void onda(Mob m, List<ServerPlayer> jugadores) {
        ServerLevel nivel = (ServerLevel) m.level();
        nivel.playSound(null, m.getX(), m.getY(), m.getZ(), SoundEvents.MACE_SMASH_GROUND, SoundSource.HOSTILE, 1.5F, 1.0F);
        nivel.sendParticles(ParticleTypes.EXPLOSION, m.getX(), m.getY() + 0.2, m.getZ(), 3, 1.0, 0.1, 1.0, 0.0);
        nivel.sendParticles(ParticleTypes.POOF, m.getX(), m.getY() + 0.2, m.getZ(), 25, 1.5, 0.1, 1.5, 0.05);
        for (ServerPlayer p : jugadores) {
            if (p.isAlive() && p.level() == nivel && m.distanceToSqr(p) <= 16.0) {
                p.hurtServer(nivel, nivel.damageSources().mobAttack(m), 8.0F);
            }
        }
    }

    private static void terminarPlaneo(MinecraftServer server, Mob m, Estado e) {
        if (e.fase == Fase.NINGUNA) {
            return;
        }
        if (m.isFallFlying()) {
            planear(server, m, false);
        }
        e.fase = Fase.NINGUNA;
        e.ticksFase = 0;
        e.enfria = Math.max(e.enfria, IslaCombateConfig.enfriamiento);
    }

    // ------------------------------------------------------------------ comandos

    private static CommandSourceStack fuente(MinecraftServer server) {
        CommandSourceStack f = server.createCommandSourceStack();
        if (SUPRIMIR != null) {
            try {
                return (CommandSourceStack) SUPRIMIR.invoke(f);
            } catch (ReflectiveOperationException | RuntimeException ex) {
                // se usa la fuente normal
            }
        }
        return f;
    }

    private static void cmd(MinecraftServer server, String comando) {
        try {
            server.getCommands().getDispatcher().execute(comando, fuente(server));
        } catch (CommandSyntaxException | RuntimeException ex) {
            // el mob pudo desaparecer o el comando no aplicar a este tipo: se ignora
        }
    }
}
