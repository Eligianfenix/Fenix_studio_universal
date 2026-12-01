# ADR-0015 — Paquete de audio como add-on del aula (sin R2)

**Fecha:** 2026-12-01
**Estado:** APROBADO
**Decisor:** Eli Gian Cortez Leonardi
**Complementa:** ADR-0013 y ADR-0014

---

## 1. Contexto

La app del cliente ya no lleva motor de voz: usa el TTS/STT del sistema. El audio de
estudio se produce en App 1 y se entrega como **paquete**, no como archivos sueltos.

Restricciones y experiencia previa:

- No se usa R2 ni ningún almacenamiento con tarjeta: la entrega es por **WhatsApp**.
- El motor anterior (v2.1) producía audios de **15 a 25 minutos por unidad extensa**;
  el peso es manejable (≈ 7–12 MB por unidad a 48–64 kbps).
- El cliente puede comprar el material procesado y, días después, el audio. El audio
  debe **autocolocarse** en el aula ya importada.
- La venta es barata y la reventa se acepta: no hay DRM.
- **No se incluye “clase”** (audio + diapositivas) en la versión inicial: más tiempo y
  más riesgo. Queda como evolución.

## 2. Decisión

### 2.1 Un solo tipo de archivo, tres clases de paquete

Se mantiene una única extensión `.fenixpack` (ZIP) y se distingue por
`manifest.kind`:

| `kind` | Contenido | Se importa cuando… |
|---|---|---|
| `BASE` | estructura + material procesado | siempre |
| `AUDIO_ADDON` | audio por unidad/bolilla + transcripción | existe (o llega después) el `BASE` |
| `UPDATE` | correcciones o ampliaciones del `BASE` | existe el `BASE` |

Ventaja: un solo MIME, un solo importador, un solo filtro de intent. El cliente no
aprende dos formatos.

### 2.2 Siempre dos paquetes, aunque la compra sea junta

Incluso si el cliente paga cátedra + audio de una vez, App 1 exporta **dos** paquetes:
`BASE` y `AUDIO_ADDON`.

Razones:

- el flujo “comprar después” es idéntico al “comprar junto”: menos ramas y menos bugs;
- el paquete base queda liviano y se puede reenviar sin arrastrar el audio;
- el audio se puede actualizar o regenerar sin tocar el aula;
- el cliente puede borrar el audio y volver a importarlo sin perder la estructura.

### 2.3 Contenido del `AUDIO_ADDON`

```
manifest.json
  kind = AUDIO_ADDON
  baseCatedraKey        hash de identidad de la cátedra base
  baseContentFingerprint huella del material base usado
  catedraKey, catedraName
  unitIds               unidades incluidas
  voiceId, bitrateKbps, totalDurationSec
  createdAtEpochMs, engineVersion, contentSha256

media.json
  items[]: id, unitId, bolillaId?, temaId?, title,
           file, mime, sizeBytes, durationSec, sha256,
           transcript?, chapters[]?

assets/audio/<id>.m4a
```

Reglas:

- **Una pista por unidad** en v1 (si una unidad es muy extensa, se parte en capítulos
  dentro de la misma pista).
- La transcripción es opcional pero recomendada: permite buscar y leer.
- El audio **no** se guarda en Room como BLOB: se copia a almacenamiento privado y en
  Room queda la ruta, el hash y los metadatos.

### 2.4 Autocolocación y compra en dos tiempos

Al importar un `AUDIO_ADDON`, App 2:

1. Verifica el hash y el esquema.
2. Busca el `BASE` por `basePackId`.
3. Valida que las unidades/bolillas referenciadas existan en la estructura.
4. Copia los audios a almacenamiento privado y crea las filas de audio vinculadas.
5. Si el `BASE` no existe todavía, guarda el audio como **pendiente** y muestra:
   “Este audio se vinculará cuando importes el aula”.
6. Si el `BASE` llega después, vincula automáticamente los pendientes por `catedraKey` y
   por IDs de unidad/bolilla.

Si la versión del `BASE` difiere, se vincula por IDs y se advierte: “Audio de una
versión anterior del aula”. Nunca se coloca en una unidad equivocada: si el ID no
existe, el ítem queda pendiente y se informa.

### 2.5 Entrega sin R2

- App 1 exporta el paquete a `Downloads`.
- La creadora lo comparte por WhatsApp como documento.
- App 2 declara un intent filter para `.fenixpack`; si el sistema no lo reconoce, el
  cliente usa “Importar paquete” con el selector SAF.
- El catálogo de la web es estático: ficha técnica, unidades, si hay audio, precio.
  Se actualiza subiendo un `catalog.json` generado por App 1.
- El APK se publica en GitHub Releases (Pages tiene tope de 25 MB por archivo).

### 2.6 Precio

- Material procesado: **ARS 3.000** por cátedra (precio de lanzamiento).
- Audio: **+ARS 2.000** por cátedra, o por unidad cuando se habilite esa modalidad.
- La reventa se acepta. El precio bajo compite con la reventa por entrega inmediata,
  aula armada y actualizaciones.

### 2.7 Fuera de alcance en v1

- “Clase” con diapositivas sincronizadas.
- Video.
- Voces múltiples.
- Suscripciones o cuentas.

## 3. Consecuencias técnicas

| Módulo | Cambio |
|---|---|
| `:core:pack` | esquema v2: `kind`, `basePackId`, `media.json`, assets binarios y **lectura en streaming** (el lector actual carga todo en memoria) |
| `:core:pack` | cola de add-ons pendientes (persistida en Room, no en memoria) |
| `:core:database` | entidad de audio vinculada a unidad/bolilla + ruta + hash + duración + transcripción |
| `:core:audio-player` | Media3/ExoPlayer: reproducción en segundo plano, velocidad, capítulos |
| `:feature:processor` (App 1) | botón “Generar audio”: guion por LLM (API) → TTS local → ensamblado → exportar `.fenixpack` |
| `:feature:processor` (App 1) | biblioteca de cátedras: `catedraKey` (hash), huella de contenido y qué add-ons se generaron |
| `:app` | filtro de intent para `.fenixpack`; pantalla de importación con progreso |
| Web | `catalog.json` estático con `hasAudio`, unidades, precio y hash |

### 3.1 Identidad por hash

`catedraKey` es el hash de identidad: universidad + facultad + carrera + cátedra + año,
normalizados (minúsculas, sin acentos, sin espacios repetidos).

**El texto del programa no forma parte de la identidad.** Un cambio de parser o de
extracción no debe generar una cátedra nueva. El programa entra en `contentFingerprint`,
junto con los textos de los documentos procesados.

`contentFingerprint` es el hash del material procesado: programa + textos de los
documentos, ordenados. Cambia si se agrega o reemplaza material; el orden de carga no
lo altera.

Ambos son determinísticos y estables entre dispositivos: la misma cátedra del mismo
programa produce la misma clave. Un add-on referencia `baseCatedraKey` +
`baseContentFingerprint`. Si la huella cambió, se vincula por IDs de unidad/bolilla y
se advierte. No se usan UUID ni IDs al azar.

Ningún nombre de cátedra, carrera, facultad o universidad se escribe en el código: todo
entra por el archivo del usuario o por configuración (ver ADR-0016).

## 4. Criterios de aceptación

| Ítem | Criterio |
|---|---|
| Importación | Un `.fenixpack` de audio se importa y aparece en la unidad correcta |
| Compra posterior | Base importada primero, audio después: se vincula solo, sin pasos extra |
| Orden inverso | Audio primero: queda pendiente y se vincula al importar la base |
| Integridad | Un audio alterado o truncado no se importa |
| Peso | Una unidad de 25 min ocupa ≤ 15 MB a 64 kbps |
| Almacenamiento | Se puede borrar el audio de una unidad sin afectar el aula |
| Sin red | La importación y la reproducción funcionan offline |

## 5. Riesgos

- **Desincronización de versiones**: se mitiga con `catedraKey` +
  `contentFingerprint` + vinculación por IDs y advertencia visible.
- **Peso del paquete**: una cátedra completa en audio puede rondar 60–120 MB. WhatsApp
  lo soporta como documento, pero conviene ofrecer “por unidad” cuando el volumen
  crezca.
- **Tiempo de síntesis**: 15–25 min de audio por unidad pueden tardar entre 20 y 60 min
  de CPU en el Moto. Se genera de a una unidad, con progreso y cancelación.
- **Reventa**: aceptada; no hay DRM.
- **Calidad del guion**: debe construirse sobre las citas del pack, no sobre
  conocimiento libre.

## 6. Pendientes

- Definir si el precio del audio se cobra por cátedra o por unidad (v1: por cátedra).
- Definir bitrate y formato final (m4a/AAC 64 kbps mono es el candidato).
- Verificar el límite de tamaño de archivo de WhatsApp en el Moto y en los teléfonos
  de los clientes.
- Evaluar “clase interactiva” recién después de cerrar App 2.
