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
  disciplinar de **síntesis** vive en los perfiles P1–P6 (ver 2.5.1); el parser no lo
  usa.
- **Catálogo comunitario**: puede listar disciplinas como metadatos de recursos
  externos; no es configuración académica del producto y queda excluido del guardián.

Se corrigió el único hardcodeo encontrado en producción: la lista de palabras
institucionales del detector de portadas incluía `"trabajo social"` y
`"ciencias sociales"`.

#### 2.5.1 Excepción controlada: perfiles académicos de síntesis (P1–P6)

Los informes de deep research **no proponen un parser por carrera**. El parser es
estructural y genérico: reconoce unidades, bolillas, módulos, ejes, bloques, guías,
partes y capítulos sin importar la disciplina.

Lo que sí especifican son **seis perfiles de síntesis** derivados de Biglan/Becher:

| Perfil | Ámbito | Criterio de verdad |
|---|---|---|
| P1-HERM | Ciencias Sociales y Humanidades | Interpretación, contexto, fuentes |
| P2-EMP | Ciencias Naturales experimentales | Evidencia, método, medición |
| P3-FORM | Matemática, Lógica, Computación | Demostración, formalización |
| P4-CLIN | Medicina, Enfermería, Farmacología | Protocolo clínico, riesgo |
| P5-NORM | Derecho, Políticas Públicas | Norma, jerarquía, jurisprudencia |
| P6-PROY | Ingenierías, Arquitectura | Diseño, cálculo, restricciones |

Fuente: `Evolucion_del_Sistema_Fenix.docx` §3.3 y
`Implementacion_del_Protocolo_Fenix_v3.md` (Fase 2, micro-prompts P1–P6). Reglas de
composición: dominancia `w_p ≥ 0.65`; secundaria `w_s ≥ 0.25`; incertidumbre si
`max(w_i) < 0.45` o `|w_1 − w_2| < 0.15`, con override manual.

Se implementan como **datos versionados** en
`domain/src/main/assets/academic_profiles/<id>.json`, con `id`, `version`, `source`,
`evidence`, `scope`, `promptRef` y `weights`.

Reglas:

- **El motor de ingesta no los usa.** Son directivas para el LLM que redacta, no para
  el parser.
- **La app funciona sin ellos**: si no hay perfil, se usa el prompt genérico.
- **Se eligen por disciplina declarada o detectada**, nunca por el nombre de una
  universidad o cátedra.
- **Cada perfil cita el informe que lo justifica.** Sin `evidence`, no se acepta.

Aparte existen heurísticas **estructurales** (sinónimos de unidad/bolilla, cascada Q24
de huérfanos, offset romano/árabe, ruido OCR `@→a`, `0→o`, `1→l`), documentadas en
`Arquitectura e Ingesta Fénix v3.0` §2 y `Dossier 3` Q3/Q10/Q24. Se aplican de forma
genérica y tampoco nombran carreras.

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
| Perfiles P1–P6 | Los seis perfiles declaran `source`, `version` y `evidence`; no alteran el parsing ni eligen por nombre de carrera |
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
