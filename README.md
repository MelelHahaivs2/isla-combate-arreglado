# Isla Combate

Mod pequeño para Fabric (Minecraft **26.2**, Java 25) que cambia el comportamiento de los enemigos de la
Isla de Charybdis (todo mob con el tag `chev_isla_mob`) y **sustituye la IA de salto/planeo de Colossal**.

- **Busca al jugador mas cercano** (48 bloques) y gira rapido hacia el.
- **Mobs de oleada** (tag `chev_isla_oleada`): siempre van a por el jugador (alcance 256, `follow_range` 128) y **brillan**.
- **Movimiento mas fluido**: `follow_range` 64, `step_height` 1.0 y +15 % de velocidad.
- **Salto corto** a 5-10 bloques (el que ya tenia la IA vieja).
- **Planeo real con elitros** (el mismo flag de planeo que usa un jugador): desde el suelo saltan hacia ti, planean
  y terminan en picado. Al aterrizar del picado hay la misma **onda de choque** de la IA vieja (8 de dano a 4 bloques).
- **Mazo con Densidad V** en los Naufragos; el picado corta el planeo para que cuente la caida.
- **Cambio a espada** (hierro / diamante / netherite segun el casco) cuando pisan suelo y estas a 4 bloques o menos.
  Vuelven al mazo, arco o tridente a mas de 8 bloques o si saltan.

## Limites del planeo

El planeo se mantiene dentro de la caja de la isla (centro = marcador `chev_isla`, 79 x 83 bloques, con 4 de margen).
Planean por encima del jugador (7 bloques) y pican al llegar a 9 bloques; si llegan por debajo, dejan de planear y
siguen andando. Se corta si salen de la zona, se alejan del jugador o pasan de 70 ticks.

## Que pasa con la IA vieja de Colossal

Colossal tiene `IslaMobAI.normal(...)` (salto, planeo falso con `setDeltaMovement` y picado). Un mixin
(`IslaMobAIMixin`) lo cancela para que no se pelee con este mod. El **Capitan conserva su IA** (`IslaMobAI.capitan`),
las espinas y la musica no se tocan. Si no quieres el reemplazo: `reemplazar_ia_vieja=false` en la config
(y entonces pon `planeo=false` y `salto_corto=false`).

Si metes este mod dentro del jar de Colossal, borra tambien la **seccion 0** de `charybdis_evento:isla`
(`isla.mcfunction`), que hace lo mismo con comandos y se pisaria con el Java.

## Compilar con GitHub

1. Crea un repositorio nuevo en GitHub y sube todo este contenido (incluida la carpeta `.github`).
2. Pestaña **Actions** -> workflow **build** -> espera el check verde.
3. Entra en esa ejecucion y descarga el artefacto **isla-combate** (contiene `isla-combate-1.1.1.jar`).

Si el build falla, copia el error de `compileJava`: suele ser un metodo que cambio de nombre.

## Compilar en local

Necesitas JDK 25 y Gradle 9.x: `gradle build`. El jar queda en `build/libs/`.

## Configuracion

Se crea `config/isla-combate.properties` al primer arranque. Cada funcion se puede apagar
(`reemplazar_ia_vieja`, `brillo_oleada`, `planeo`, `salto_corto`, `onda`, `espada`, `objetivo`, `movimiento`, `densidad`) y las
distancias se pueden ajustar. Al arrancar, el log muestra una linea `[isla_combate] planeo: ...` que dice por que
via se activa el planeo y si el reemplazo de la IA vieja esta activo.

## Notas tecnicas

- Los cambios de objetos y atributos se hacen con comandos por UUID (`item replace`, `attribute`, `tag`), con la
  misma sintaxis que ya usa el datapack de Colossal. Los mobs reciben los tags `chev_isla_combate` y `chev_isla_espada`.
- El flag de planeo (`Entity.setSharedFlag(7, ...)`) y el silenciado de la salida de comandos se buscan por reflexion.
  Si alguno no existe en la version, hay alternativa (`data merge ... {FallFlying:1b}` / salida normal) y el mod
  compila y arranca igual.
- El mixin tiene `require = 0`: si Colossal renombra `normal`, el juego arranca, solo se pierde el reemplazo.
