# Perfiles de ingesta

Los perfiles son **datos**, no código. Permiten que el motor de Fénix Studio lea mejor
distintas tradiciones académicas sin hardcodear carreras en el parser.

Un perfil se activa por señales del documento (palabras estructurales, formato, idioma),
nunca por un `if` sobre el nombre de la carrera. Si no hay coincidencia, el motor usa el
comportamiento genérico: **ningún perfil es requisito para procesar**.

## Contrato mínimo

Cada archivo `<id>.json` debe declarar:

| Campo | Obligatorio | Descripción |
|---|---|---|
| `id` | sí | Identificador del perfil |
| `version` | sí | Entero; subir cuando cambia el perfil |
| `source` | sí | `deep_research`, `experto` o `corpus` |
| `evidence` | sí | Enlace, cita o nota que justifica el perfil |
| `detection` | sí | Señales que lo activan (keywords estructurales, MIME, idioma) |
| `structureHints` | no | Sinónimos de unidad/punto, numeración, jerarquía |
| `citationStyle` | no | `apa7` u otro |
| `ocrHints` | no | Preferencia de OCR e idiomas |

## Ejemplo

```json
{
  "id": "perfil-estructural-generico",
  "version": 1,
  "source": "corpus",
  "evidence": "Corpus de prueba interno, 41 documentos de 5 formatos",
  "detection": {
    "keywords": ["programa", "unidad", "bolilla", "bibliografia"]
  },
  "structureHints": {
    "unitSynonyms": ["unidad", "modulo", "eje"],
    "pointSynonyms": ["bolilla", "punto", "tema"]
  },
  "citationStyle": "apa7",
  "ocrHints": {
    "preferOcr": false,
    "languages": ["es"]
  }
}
```

## Prohibido

- Condicionar el procesamiento a una cátedra, carrera o universidad concreta.
- Excluir documentos por disciplina.
- Un perfil sin `source`, `version` o `evidence`.

El guardián `scripts/verificar_sin_hardcodeos.sh` valida el contrato de estos archivos.
