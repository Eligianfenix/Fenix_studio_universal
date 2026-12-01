# ADR-0016 — Identidad por hash y regla anti-hardcodeo académico

**Fecha:** 2026-12-01
**Estado:** APROBADO
**Decisor:** Eli Gian Cortez Leonardi
**Complementa:** ADR-0013, ADR-0014 y ADR-0015

---

## 1. Contexto

El ADR-0015 había definido un `packId` estable por cátedra. La creadora propuso algo
más simple y correcto: **un hash calculado al procesar la cátedra de un programa**. No
tiene sentido procesar dos veces la misma cátedra; si un cliente nuevo pide el mismo
material, se reutiliza el que ya está en el dispositivo.

También advirtió un riesgo central: Fénix Studio sirve para **cualquier carrera,
cátedra y facultad**. Un nombre hardcodeado puede sesgar el parser o romper el flujo de
otra disciplina.

## 2. Decisión

### 2.1 Dos hashes, no uno

Un solo hash no alcanza porque hay dos preguntas distintas:

| Pregunta | Respuesta | Cuándo cambia |
|---|---|---|
| ¿Qué cátedra es? | `catedraKey` | cambia la universidad, facultad, carrera, cátedra o año |
| ¿Qué material se procesó? | `contentFingerprint` | cambia el programa o algún documento |

**`catedraKey`** = SHA-256 de:

```
universidad + facultad + carrera + cátedra + año del programa
```

**`contentFingerprint`** = SHA-256 de:

```
texto del programa + hashes ordenados de los textos de cada documento
```

Reglas de normalización para ambos: minúsculas, sin acentos, sin espacios repetidos,
sin puntuación de borde. Se calcula sobre el **texto extraído**, nunca sobre los bytes
del PDF ni sobre el nombre del archivo.

**El texto del programa no entra en `catedraKey`.** Si el parser cambia y extrae el
programa de otra forma, la identidad de la cátedra no debe romperse. El programa entra
en `contentFingerprint`.

### 2.2 Sin UUID ni IDs aleatorios

No se generan identificadores al azar. La misma cátedra del mismo programa produce la
misma clave en cualquier dispositivo. Eso permite:

- reutilizar material ya procesado sin volver a procesarlo;
- vincular un audio comprado meses después;
- comparar paquetes entre dispositivos;
- reconstruir la biblioteca desde los paquetes si se pierde la base.

### 2.3 Biblioteca de cátedras en App 1

App 1 mantiene un registro local indexado por `catedraKey`:

```
catedraKey, contentFingerprint, universidad, facultad, carrera, cátedra, año,
unidades, fecha de procesamiento, ruta del pack base, ruta del pack de audio,
versión del motor, estado
```

Cuando un cliente pide una cátedra que ya está en la biblioteca, App 1 **exporta** el
paquete existente; no vuelve a procesar. Si el material cambió, se genera un nuevo
`contentFingerprint` para la misma `catedraKey`.

### 2.4 Add-ons

Un `AUDIO_ADDON` referencia:

```
baseCatedraKey        = catedraKey del BASE
baseContentFingerprint = contentFingerprint del BASE usado
```

App 2 vincula por `catedraKey`; si la huella difiere, vincula por IDs de unidad/bolilla
y advierte “audio de una versión anterior”. Si el BASE no está, deja el audio pendiente
y lo vincula cuando llegue.

### 2.5 Regla inmutable: nada de nombres académicos hardcodeados

> **L_INV_ACAD_1**: ningún nombre de carrera, cátedra, facultad o universidad se
> escribe en el código de producción, en prompts, en seeds, en valores por defecto ni
> en la configuración inicial. Todo entra por el archivo del usuario o por datos que la
> persona declara.

Aplicación concreta:

- **Producción**: prohibido `"Trabajo Social"`, `"Antropología"`, `"UNSJ"`, etc.
- **Tests**: usar nombres sintéticos (`Cátedra de prueba`, `Carrera de prueba`). Los
  fixtures reales se leen desde `catedras de prueba/` en tiempo de ejecución, nunca se
  transcriben al código.
- **Prompts**: genéricos; el nombre de la cátedra se inyecta como dato.
- **Parser**: las palabras clave del núcleo deben ser estructurales (`programa`,
  `unidad`, `bolilla`, `bibliografía`, `objetivos`, `contenidos`). El conocimiento
  disciplinar vive en perfiles de ingesta (ver 2.5.1), no en el parser.
- **Catálogo comunitario**: puede listar disciplinas como metadatos de recursos
  externos; no es configuración académica del producto y queda excluido del guardián.

Se corrigió el único hardcodeo encontrado en producción: la lista de palabras
institucionales del detector de portadas incluía `"trabajo social"` y
`"ciencias sociales"`.

#### 2.5.1 Excepción controlada: perfiles de ingesta

No todas las carreras se leen igual. Un programa de Derecho usa “bolillas”; Medicina
trabaja con módulos, tablas y figuras; Ingeniería trae fórmulas y unidades; una
facultad puede numerar distinto. Ignorar eso empobrece el motor.

La excepción se implementa **como datos, no como código**:

```
core/document-engine/src/main/assets/ingestion_profiles/<id>.json
```

Campos mínimos:

```json
{
  "id": "perfil-estructural-generico",
  "version": 1,
  "source": "deep_research|experto|corpus",
  "evidence": "enlace o nota que justifica el perfil",
  "detection": { "keywords": ["..."], "mimeHints": ["..."] },
  "structureHints": { "unitSynonyms": ["..."], "pointSynonyms": ["..."] },
  "citationStyle": "apa7|otro",
  "ocrHints": { "preferOcr": false, "languages": ["es"] }
}
```

Reglas:

- **El motor funciona sin ningún perfil.** Si no hay coincidencia, se usa el
  comportamiento genérico. Un perfil no puede ser requisito para procesar.
- **Selección por evidencia**, no por nombre: el perfil se elige por señales del
  documento (palabras estructurales, formato, idioma), nunca por un `if` sobre la
  carrera.
- **Todo perfil declara `source`, `version` y `evidence`.** El deep research del motor
  puede proponerlos; sin justificación, no se acepta.
- **Los perfiles son aditivos y auditables.** Se pueden versionar, comparar y actualizar
  sin recompilar el motor.
- **El guardián no los escanea como código**, pero valida que cada JSON tenga `source`,
  `version` y `evidence`.

Lo que sigue prohibido, incluso en perfiles: condicionar el procesamiento a una cátedra
o universidad concreta, o excluir documentos por disciplina. Un perfil mejora la
detección; no decide qué carreras existen.

### 2.6 Guardián ejecutable

`scripts/verificar_sin_hardcodeos.sh` recorre el código de producción y falla si
encuentra nombres concretos de carreras o instituciones. También valida que los
perfiles de ingesta declaren `source`, `version` y `evidence`. Se ejecuta antes de cada
commit de features y, cuando exista CI, en el pipeline.

## 3. Consecuencias

| Área | Cambio |
|---|---|
| `:core:pack` | `FenixPackManifest` usa `catedraKey` + `contentFingerprint` + `kind` + `baseCatedraKey`/`baseContentFingerprint`; se elimina `packId`/`catedraId` |
| `:core:pack` | `CatedraKey.compute(...)` y `CatedraKey.contentFingerprint(...)` con normalización y tests |
| App 1 | biblioteca de cátedras por `catedraKey`; reexportar sin reprocesar |
| App 2 | vinculación de add-ons por `catedraKey`; cola de pendientes en Room |
| Detector de portadas | se quitaron las disciplinas de la lista de palabras institucionales |
| Proceso | guardián anti-hardcodeo antes de commits de features |

## 4. Criterios de aceptación

| Ítem | Criterio |
|---|---|
| Estabilidad | Misma universidad/facultad/carrera/cátedra/año → misma `catedraKey` en dos dispositivos |
| Sensibilidad | Cambiar facultad, carrera o año → `catedraKey` distinta |
| Parser | Cambiar el texto extraído del programa **no** cambia `catedraKey`, pero sí `contentFingerprint` |
| Orden | Reordenar la carga de documentos no cambia `contentFingerprint` |
| Reutilización | Un segundo cliente de la misma cátedra recibe el paquete ya procesado, sin reprocesar |
| Motor genérico | Con cero perfiles de ingesta, el motor procesa el corpus de prueba sin fallar |
| Perfiles | Todo perfil declara `source`, `version` y `evidence`; el motor lo elige por señales, no por nombre |
| Hardcodeo | El guardián pasa en verde sobre el código de producción |

## 5. Riesgos

- **Errores de tipeo en los metadatos**: “Cátedra I” y “Catedra 1” producen claves
  distintas. Mitigación: normalización + confirmación en la UI de App 1 y, más adelante,
  alias manuales.
- **Cátedras paralelas** con la misma facultad, carrera, cátedra y año: colisionan. Si
  ocurre, se agrega un campo `variant` (turno/comisión) al descriptor; no se resuelve
  con el texto del programa para no atar la identidad al parser.
- **Cambio de año del programa**: es una cátedra nueva a los ojos del sistema. Es lo
  deseado: el material y el audio de un año no se mezclan con los del siguiente.
