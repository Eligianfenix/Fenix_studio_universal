#!/usr/bin/env bash
#
# Guardián anti-hardcodeo académico.
#
# Fénix Studio sirve para cualquier carrera, cátedra y facultad. Ningún nombre
# concreto de carrera, cátedra, facultad o universidad debe vivir en el código de
# producción, en prompts, en seeds ni en la configuración por defecto.
#
# Uso: ./scripts/verificar_sin_hardcodeos.sh
# Sale con código 1 si encuentra una coincidencia.

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

# Nombres concretos usados en el pasado o propias de una sola institución.
# La lista es un tripwire: si aparece uno, hay que justificarlo o quitarlo.
PATRONES=(
  "trabajo social"
  "antropolog"
  "sociolog"
  "abogac"
  "universidad nacional de san juan"
  "unsj"
)

EXCLUDE_DIRS=(
  "./build"
  "./app/build"
  "./.git"
  "./_archive"
  "./scratch"
  "./catedras de prueba"
  "./axiom plan fenix studio"
  "./feature/community"
  "./app/src/test"
  "./app/src/androidTest"
  "./core/pack/src/test"
  "./core/document-engine/src/test"
  "./domain/src/test"
  "./feature/classrooms/src/test"
  "./feature/fenix-docs/src/test"
  "./feature/settings/src/test"
  "./feature/processor/src/test"
  "./feature/home-chat/src/test"
  "./feature/auth/src/test"
)

EXCLUDES=()
for dir in "${EXCLUDE_DIRS[@]}"; do
  EXCLUDES+=(--exclude-dir="$(basename "$dir")")
done

FILES=()
while IFS= read -r -d '' file; do
  FILES+=("$file")
done < <(
  find app core domain feature \
    -type f \( -name "*.kt" -o -name "*.kts" -o -name "*.xml" \) \
    ! -path "*/build/*" \
    ! -path "*/src/test/*" \
    ! -path "*/src/androidTest/*" \
    ! -path "feature/community/*" \
    -print0
)

if [ "${#FILES[@]}" -eq 0 ]; then
  echo "OK: no hay archivos para revisar."
  exit 0
fi

FAILED=0
for patron in "${PATRONES[@]}"; do
  if grep -rniI --include="*.kt" --include="*.kts" --include="*.xml" \
      -- "$patron" "${FILES[@]}" 2>/dev/null; then
    echo "HARDCODEO: '$patron' aparece en código de producción."
    FAILED=1
  fi
done

if [ "$FAILED" -ne 0 ]; then
  echo
  echo "Regla: los nombres de carreras, cátedras y facultades entran por el archivo"
  echo "del usuario o por configuración. Nunca por código."
  exit 1
fi

# Los perfiles de ingesta son datos declarativos: pueden describir disciplinas,
# pero deben declarar de dónde salen y estar versionados.
PROFILE_DIR="core/document-engine/src/main/assets/ingestion_profiles"
if [ -d "$PROFILE_DIR" ]; then
  shopt -s nullglob
  PROFILES=("$PROFILE_DIR"/*.json)
  shopt -u nullglob
  for profile in "${PROFILES[@]}"; do
    for field in source version evidence; do
      if ! grep -q "\"$field\"" "$profile"; then
        echo "PERFIL INCOMPLETO: $profile no declara '$field'."
        FAILED=1
      fi
    done
  done
  if [ "$FAILED" -ne 0 ]; then
    echo
    echo "Regla: todo perfil de ingesta declara source, version y evidence."
    exit 1
  fi
fi

echo "OK: sin hardcodeos académicos en producción."
