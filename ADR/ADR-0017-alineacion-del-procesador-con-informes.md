# ADR-0017 — Alineación del procesador con los informes v3/DR y cierre de brechas

**Fecha:** 2026-12-01
**Estado:** APROBADO (bloquea P-05b y la Etapa 1 hasta cerrar P0)
**Decisor:** Eli Gian Cortez Leonardi
**Fuentes:** `Arquitectura e Ingesta Fénix v3.0.docx`, `Implementacion_del_Protocolo_Fenix_v3.docx`, `Dossier 3`, serie DR-02/05/08/09/10/11 (ver índice §3.5 y §3.6).

---

## 1. Contexto

Se localizaron y verificaron los informes de investigación del procesador. El motor
nativo actual implementa una parte, pero **no respeta varios puntos estructurales** de
los informes. Construir P-05b, P-06 o la Etapa 1 sobre esta base produciría citas
incorrectas, documentos truncados y pérdida de trabajos.

La jerarquía de fuentes queda fija:

1. `Arquitectura e Ingesta Fénix v3.0.docx` y `Implementacion_del_Protocolo_Fenix_v3.docx` — **fuente primaria** del procesador v3.
2. `Dossier 3` — auditoría forense y 105 resoluciones.
3. Serie DR — contexto metodológico (PWA), aplicable en principios, no en stack.
4. `Evolucion_del_Sistema_Fenix.docx` — perfiles P1–P6 y límites de hardware.

## 2. Decisión

### 2.1 Brechas P0 (bloqueantes)

| # | Brecha | Evidencia | Por qué bloquea |
|---|---|---|---|
| 1 | **Confusión entre triaje y extracción: el tope de 15 páginas trunca el contenido** | `PreIngestionGuardian.MAX_TOC_SCAN_PAGES` reutilizado en `DocumentExtractionEngine.maxSamplePages` y `PreIngestionEngine.prepare` | Programas de 15–30 páginas y PDFs de 600 páginas nunca llegan completos al parser. Se pierden unidades y bibliografía |
| 2 | **Extracción sin orden de lectura** | `PdfDocumentExtractor` usa `PDFTextStripper` sin `setSortByPosition` ni coordenadas; sin detección de columnas/gutters | Un programa a dos columnas se fusiona línea a línea y el parser recibe texto ininteligible (DR-08 Fase 0) |
| 3 | **Parser sin esqueleto ni catálogo bibliográfico** | `CurricularSyllabusParser` devuelve `citedBibliographyLines` crudas; no hay catálogo `bib_*` ni `linked_bib_ids` | El mapeo archivo↔cita no tiene IDs estables; se duplica bibliografía y se pierden vínculos (DR-08 Fases 1–2) |
| 4 | **Umbral de asignación y fallback incompletos** | `CatedraPreorderedMapper` usa 0.60; el informe fija 0.72 para asignación fuerte y Q24 para huérfanos; falta `GLOBAL_REFERENCE_MATERIAL` | Asignaciones débiles pasan como fuertes y los huérfanos no siguen la cascada |
| 5 | **Cola en memoria, no persistente** | `FenixProcessingQueueManager` usa `Mutex`; no hay `WorkManager` ni checkpoints por etapa | Al cerrar la app o matar el proceso se pierde el trabajo (v3 §0.8; DR-09) |
| 6 | **Etiquetado epistémico forzado** | La cola crea `ProtocolBlockEntity` con `FUENTE` y `EMPIRICAL_FACT` por defecto | Todo lo generado se declara fuente, contra la separación hecho/interpretación del `OntologicalLinter` y Dossier 3 Q18/Q30 |

#### 2.1.1 Regla de completitud (corrección 2026-12-01, conforme al informe)

**Ningún documento se trunca.** El informe es explícito (`Arquitectura e Ingesta Fénix v3.0.docx`, §2):

- **Programa analítico:** `CurricularSyllabusParser` lo parsea **completo** con un FSM
  de 5 estados. Sin tope de páginas.
- **Lote de PDFs candidatos:** `PdfCandidateExtractor` inspecciona **solo las primeras
  3 páginas** (portada, créditos, TOC) **para triaje** — metadatos, autores, `pageOffset`
  romano/arábigo —, no como límite del contenido.
- **Material de cada punto:** se procesa **completo** en las Fases 1–5 del worker
  (`FenixProcessingQueueManager` / `PointProcessingWorker`), generando las Partes A–F
  con cobertura del 100% de los conceptos, mapeo 1:1 y anclaje a `[FUENTE]`.
- **Rangos:** se usan para memoria y checkpoints, **nunca para omitir contenido**.

El bug del código actual (`MAX_TOC_SCAN_PAGES = 15` reutilizado como tope de
extracción) contradice el informe y debe eliminarse: el triaje muestrea 3 páginas de
cada candidato; el programa y el material se procesan completos.



### 2.2 Brechas P1 (necesarias para que sea usable)

| # | Brecha | Evidencia | Decisión |
|---|---|---|---|
| 7 | **Cuatro moldes curriculares como datos, no como ramas** | DR-10 §2: `UNIT_BASED`, `WEEKLY_CHRONO`, `PBL_CASE` y el modular por competencias | Implementar un registro de moldes (Strategy) con señales versionadas; el cuarto molde no tiene `id` en DR-10, se declara como extensión explícita |
| 8 | **HITL de arquetipo y ubicación bibliográfica** | DR-10 §4: dos preguntas visuales y *Smart Default* | Pantalla de confirmación con borrador + texto original; no preguntar por cada nodo |
| 9 | **Confianza estructural y degradación elegante** | DR-11: abortar el AST bajo 65–70%; fallback regex y flat chunking | Calcular score de parsing por bloque; si cae, preservar texto y marcar revisión |
| 10 | **LLM opcional con esquema y reparación** | DR-08: JSON Schema, `jsonrepair`, presupuesto de tokens | `ChatCompletionTransport` debe soportar `response_format`, reparar JSON y acotar `max_tokens`; la ingesta debe funcionar sin LLM |

### 2.3 Brechas P2 (cobertura)

- DOCX con jerarquía de encabezados (no borrar `w:pStyle` con regex).
- `.doc` binario (OLE): requiere `Apache POI HWPF` o conversión explícita; hoy no hay extractor y no se promete hasta implementarlo.
- XLSX/XLSM (`sharedStrings.xml` + `sheetN.xml`).
- PPTX con `presentation.xml`, notas del orador y diapositivas ocultas.
- OCR con `boundingBox` de ML Kit y corrección de skew.
- Reconciliación de bibliografía huérfana (modelos A/B/C/D de DR-08b).

### 2.4 Correcciones documentales

- `split-view` pertenece a **DR-10 §5.3** (borrador + texto original), no a DR-11. Se corrige la atribución del índice.
- `Dossier 2` es un **prompt**, no un informe.
- `Dossier 1` duplica el Tomo I de `Implementacion_del_Protocolo_Fenix_v3`.
- Las versiones `.md` de los informes v3 son conversiones incompletas; la fuente es el `.docx`.

## 3. Orden de ejecución

```
P0-1  Triaje muestreado + ingesta completa (100% de páginas/bloques, streaming, checkpoints)
P0-2  Orden de lectura: coordenadas, columnas, tablas
P0-3  Parser Fase 1/2: esqueleto, catálogo bib, linked_bib_ids
P0-4  Mapeo: 0.72, Q24, rol global, citas ancladas
P0-5  WorkManager + checkpoints en Room
P0-6  Etiquetado epistémico correcto
P1-7  Registro de 4 moldes + HITL
P1-8  Confianza estructural + fallback regex/flat
P1-9  JSON Schema + reparación + presupuesto
P2    DOCX/XLSX/PPTX/bbox/skew/reconciliación
```

Ninguna pantalla nueva de P-05b/P-06 se construye hasta cerrar P0-1 a P0-6.

## 4. Consecuencias

- El motor se vuelve más lento en documentos largos, pero correcto: se procesa completo, por páginas o bloques, con checkpoints. Los rangos son de memoria, no de contenido.
- El parser cambia de contrato: de `List<ParsedSyllabusUnit>` con líneas crudas a grafo + catálogo + citas con IDs.
- La cola deja de ser un objeto en memoria y pasa a `WorkManager` + Room; P-06 observa la base, no una lista simulada.
- El mapeo se vuelve más conservador: menos asignaciones automáticas, más revisión humana, citas verificables.
- La app sigue funcionando sin LLM; el LLM es un acelerador opcional, no un requisito.

## 5. Criterios de aceptación

| Ítem | Criterio |
|---|---|
| Extracción | Un programa de 30 páginas y un PDF de 600 se procesan **completos**; ninguna página se omite por un tope. Los rangos solo limitan memoria y permiten reanudar |
| Layout | Un programa a dos columnas produce texto en orden de lectura correcto |
| Parser | Cada cita tiene `bib_id` y cada punto declara `linked_bib_ids` |
| Mapeo | Asignación fuerte ≥0.72; huérfanos siguen Q24; citas con página/rango |
| Cola | Cerrar y reabrir la app reanuda el trabajo sin duplicar ni perder |
| Epistémico | Ningún bloque generado se guarda como `FUENTE` por defecto |
| Sin LLM | El pipeline completo funciona offline; el LLM solo mejora la ambigüedad |
| Corpus | Manifiesto de casos DR-11 con extractos sintéticos; PDFs completos fuera del repo |

## 6. Riesgos

- **Tiempo**: P0 es un bloque de trabajo real; no es un ajuste cosmético.
- **Regresiones**: cambiar el parser afecta tests y el mapper. Se migra con tests nuevos, no reescribiendo a ciegas.
- **Sobreajuste a los informes**: el código del `.docx` es referencia; se adapta a PDFBox/ML Kit/Room, no se copia literal.
- **Moldes**: el cuarto arquetipo no tiene identificador en DR-10; se documenta como extensión y se valida con HITL.

## 7. Regla de bloqueo

Antes de modificar el procesador se leen los informes de §3.6 y se cita la sección que
justifica el cambio. Si un informe no está disponible, se restaura desde
`/media/eli/E01F-0519/fenix_studio_vault/` y se verifica su SHA-256.
