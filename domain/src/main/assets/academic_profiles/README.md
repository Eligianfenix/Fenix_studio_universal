# Perfiles académicos de síntesis (P1–P6)

Estos perfiles **no son reglas de ingesta**. El parser de Fénix Studio es estructural y
genérico: reconoce unidades, bolillas, módulos, ejes, bloques, guías, partes y
capítulos sin importar la carrera. Los perfiles P1–P6 son directivas para el modelo
que **redacta** el material (resúmenes, guías, preguntas), porque no todas las
disciplinas razonan igual.

Fuente: `Evolucion_del_Sistema_Fenix.docx` §3.3 y
`Implementacion_del_Protocolo_Fenix_v3.md` (Fase 2, micro-prompts P1–P6).

| Perfil | Ámbito | Criterio de verdad |
|---|---|---|
| P1-HERM | Ciencias Sociales y Humanidades | Interpretación, contexto, debate de fuentes |
| P2-EMP | Ciencias Naturales y Exactas experimentales | Evidencia empírica, método, medición |
| P3-FORM | Matemática, Lógica, Computación | Demostración, formalización, algoritmo |
| P4-CLIN | Medicina, Enfermería, Farmacología | Protocolo clínico, evidencia, riesgo |
| P5-NORM | Derecho, Políticas Públicas | Norma, jerarquía, jurisprudencia |
| P6-PROY | Ingenierías, Arquitectura | Diseño, cálculo, restricciones de proyecto |

Reglas de composición (Evolución §3.3):

- dominancia si `w_p ≥ 0.65`;
- inyección secundaria si `w_s ≥ 0.25`;
- incertidumbre si `max(w_i) < 0.45` o `|w_1 − w_2| < 0.15`, con override manual.

## Contrato mínimo de cada archivo `<id>.json`

| Campo | Obligatorio | Descripción |
|---|---|---|
| `id` | sí | `P1-HERM` … `P6-PROY` |
| `version` | sí | Entero; subir cuando cambia el perfil |
| `source` | sí | `deep_research` |
| `evidence` | sí | Documento + sección que lo justifica |
| `scope` | sí | Ámbitos disciplinares que cubre |
| `promptRef` | sí | Referencia al micro-prompt del informe |
| `weights` | sí | `dominance`, `secondary`, `uncertainty` |

## Prohibido

- Usar estos perfiles para decidir **cómo se parsea** un documento.
- Condicionar el procesamiento a una cátedra, carrera o universidad concreta.
- Crear un perfil sin `source`, `version` y `evidence`.
- Inventar umbrales o disciplinas que no estén en los informes.

El guardián `scripts/verificar_sin_hardcodeos.sh` valida el contrato de estos archivos.
