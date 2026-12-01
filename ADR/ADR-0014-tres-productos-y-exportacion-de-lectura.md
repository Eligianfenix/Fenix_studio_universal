# ADR-0014 — Tres productos separados y exportación de lectura en App 2

**Fecha:** 2026-12-01
**Estado:** APROBADO
**Decisor:** Eli Gian Cortez Leonardi
**Complementa:** ADR-0013

---

## 1. Contexto

El ADR-0013 definió tres productos (App 1 Taller, App 2 Aula, web Vidriera) y dejó abierta la posibilidad de unificar la web con App 2 en una sola PWA para reducir mantenimiento. También quedó abierto qué puede exportar el cliente desde App 2.

La creadora resolvió:

- mantener **tres artefactos separados**;
- dejar la **versión de escritorio** para cuando los tres estén maduros;
- impedir que el cliente obtenga el motor de procesamiento, incluso con ingeniería inversa;
- permitir que el cliente **exporte a PDF o DOCX** el material ya procesado, para conservarlo de solo lectura.

## 2. Decisión

### 2.1 Web = PWA delgada

La página web es una **PWA instalable**, pero sin claves, sin paquetes y sin material del cliente:

- catálogo de paquetes existentes;
- cotizador (cátedra completa o unidades/bolillas/temas);
- pedido con código único y derivación a WhatsApp;
- último catálogo cacheado para consulta offline.

No usa `localStorage` para secretos porque **no maneja secretos**. No necesita Keystore, no necesita almacenar documentos y no necesita servicio de fondo.

### 2.2 App 2 = nativa, sin motor

App 2 sigue siendo Android nativo. El motor de procesamiento **no se incluye**: la restricción se implementa por dependencias, no por un flag.

- Sin `:core:document-engine` (PDFBox, ML Kit, extractores).
- Sin `:feature:processor` (P-05, P-05a, P-05b, P-06).
- Sin parser curricular, sin matcher, sin sanitizador de ingesta.
- Claves del cliente en **Android Keystore + AES-256-GCM** (ya implementado).
- Paquetes y notas en almacenamiento privado + Room.

**Principio:** la ausencia del motor es la protección. La ofuscación solo encarece el intento; no tener el código lo impide. App 1 no se distribuye y su keystore se resguarda.

### 2.3 App 1 = privada

App 1 conserva el motor completo, la administración de precios y el empaquetado. No se publica, no se comparte y no se sube a la web. Si se pierde el teléfono, el motor no está en ningún artefacto público.

### 2.4 Exportación de lectura en App 2

El cliente puede exportar el material procesado a **PDF** y **DOCX**, en modo solo lectura:

| Aspecto | Definición |
|---|---|
| Alcance | Una unidad, una bolilla o el aula completa |
| Contenido | Árbol, títulos, resúmenes, guías, citas con fuente y metadatos del paquete |
| Formato PDF | `android.graphics.pdf.PdfDocument` + `StaticLayout` (sin dependencias nuevas) |
| Formato DOCX | Escritor OOXML mínimo propio (`document.xml`, `styles.xml`, `[Content_Types].xml`, relaciones) |
| Metadatos | Cátedra, unidad, `packId`, fecha, “Material procesado por Fénix Studio” |
| Límites | Sin archivos originales, sin motor, sin claves |
| Edición | No editable; el cliente puede leer, imprimir o compartir su copia |

La exportación **no** habilita procesamiento: es una salida de lectura del derivado.

### 2.5 Escritorio, después

No se planifica ahora. Cuando los tres productos estén estables:

- `:core:pack` y el cálculo de precios ya son Kotlin puro y se reutilizan.
- El motor documental necesitará un adaptador de escritorio (PDFBox desktop + OCR), porque hoy depende de Android.
- El escritorio serviría para automatizar el procesamiento por lotes, no para el cliente.

## 3. Consecuencias

### 3.1 Dependencias

| Módulo | App 1 | App 2 | Web |
|---|---|---|---|
| `:core:document-engine` | sí | **no** | no |
| `:feature:processor` | sí | **no** | no |
| `:feature:pricing` (nuevo) | sí | no | lee JSON |
| `:core:pack` (nuevo) | exporta | importa | no |
| `:core:export` (nuevo) | opcional | sí | no |
| `:core:database`, `:domain`, `:core:network-ai`, `:core:security-vault`, `:core:designsystem` | sí | sí | no |

### 3.2 Verificación obligatoria

- `unzip -l app-student.apk` no debe listar `com/tom_roush/**`, `com/google/mlkit/**` ni clases de `:feature:processor`.
- El PDF exportado abre en un lector estándar y conserva títulos y citas.
- El DOCX exportado abre en Word y LibreOffice sin reparaciones.
- El paquete importado en App 2 no puede disparar ninguna extracción.

### 3.3 Riesgos

- **DOCX mínimo:** sin estilos complejos ni tablas avanzadas. Se resuelve con un subconjunto documentado y pruebas de apertura.
- **PDF manual:** la paginación y los saltos se implementan a mano; hay que probar con textos largos.
- **Exportación compartida:** el cliente puede reenviar su PDF/DOCX. Se acepta; contiene el derivado, no los originales.
- **App 1 comprometida:** si el teléfono se pierde o se rootea, el motor queda expuesto. Mitigación: cifrado del dispositivo, bloqueo de la app y no distribuir App 1.

## 4. Criterios de aceptación

| Ítem | Criterio |
|---|---|
| Separación | App 2 compila y funciona sin los módulos del motor |
| Seguridad | Las claves del cliente sobreviven al cierre y no se guardan en texto plano |
| Export PDF | Un aula completa se exporta y se lee con títulos, citas y metadatos |
| Export DOCX | Abre en Word/LibreOffice sin errores de reparación |
| Web | Catálogo y cotizador funcionan sin backend ni cuentas |
| Desktop | Se evalúa recién al cerrar las tres etapas anteriores |
