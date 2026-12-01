# ADR-0013 — Arquitectura nativa, dos apps y Paquete Fénix

**Fecha:** 2026-11-30
**Estado:** APROBADO
**Decisor:** Eli Gian Cortez Leonardi
**Reemplaza:** la discusión abierta PWA vs. APK vs. híbrido

---

## 1. Contexto

Durante noviembre se auditó en paralelo:

- la app Android nativa (`/home/eli/fenix_studio`): ~29k líneas Kotlin, 16 módulos, motor documental real, bóveda BYOK con Keystore, router de proveedores, matcher difuso probado; P-05b a P-08 en maqueta.
- la PWA legada (`~/biblioteca-fenix-v3`): ~18k líneas JS vanilla, backend Cloudflare/Postgres abandonado, navegación rota, claves en texto plano, estudio 70% maqueta; el editor es lo único valioso.
- restricciones externas 2026: TWA exige dominio HTTPS con `assetlinks.json`; WebView suma ~73% de RAM y ~106% de CPU; el Renderer muere en equipos de 4 GB; Capacitor no tiene OCR/PDF/Keystore oficiales gratuitos; Play exige AAB y `targetSdk 36` desde el 31/08/2026.

El objetivo declarado por la creadora es una app móvil que procese cualquier tipo de documento de cualquier cátedra y carrera, arme automáticamente el árbol de unidades/bolillas/temas, autocoloque el material, y genere una base local que alimente al Maestro Fénix. Esa app debe sostener además un modelo de ingresos: la creadora procesa y vende el material ya trabajado.

## 2. Decisión

### 2.1 Plataforma

La app continúa siendo **Android nativo (Kotlin + Compose)**. Se descarta revivir la PWA, empaquetarla como TWA o meterla en una WebView.

### 2.2 Tres productos, un contrato

| Producto | Nombre | Quién lo usa | Qué contiene |
|---|---|---|---|
| **P1** | App 1 — Taller | Solo la creadora | Motor completo de pre-ingesta/ingesta, parser, mapeo, árbol, administración de precios, ingreso de pedidos y **exportación de Paquete Fénix** |
| **P2** | App 2 — Aula | Cliente | **Importación** de paquetes, aulas/salas, Maestro Fénix, FSRS, tareas, investigación local y web. **Sin motor de procesamiento** |
| **P3** | Web — Vidriera | Público | Catálogo, cotizador, pedido con código y derivación a WhatsApp. Sin cuentas, sin backend de usuarios |

El contrato entre los tres es el **Paquete Fénix** y el **`pricing.json`**.

### 2.3 App 1 — Taller

- Conserva `:core:document-engine`, `:feature:processor`, la bóveda y el router.
- Agrega administración de precios (global, versionada), ingreso/revisión de pedidos y empaquetado.
- Es la **fuente de verdad** del precio y del catálogo.
- Funciona offline; publica `pricing.json` y `catalog.json` cuando la creadora decide.

### 2.4 App 2 — Aula

- No incluye `:core:document-engine` ni `:feature:processor`: la ausencia del motor es la restricción, no un flag.
- Importa paquetes por archivo (SAF) y por enlace HTTPS, valida hash/versión y los aplica a Room en una transacción.
- Genera el aula y la sala a partir de la estructura del paquete.
- Permite que el cliente **suba documentos propios como enriquecimiento**, marcados como `APORTADO_POR_USUARIO`; esos documentos **nunca** se presentan como currícula procesada ni disparan el motor.
- Chat, FSRS, tareas e investigación profunda sobre material procesado + aportado + web.

### 2.5 Web — Vidriera

- Catálogo de paquetes existentes y **solicitud de procesamiento nuevo**.
- Cotizador: el cliente elige cátedra completa o unidades/bolillas/temas y ve un **precio estimado**.
- Un pedido puede mezclar ítems existentes y solicitudes nuevas; genera **un código** (`ANT-2026-014`) y **un total**.
- El botón de compra abre WhatsApp con el resumen precargado.
- El pago es manual (alias + comprobante) en esta etapa. La creadora confirma el precio final tras ver el material.
- No hay login, ni carrito persistente, ni cobro dentro de la app.

### 2.6 Paquete Fénix

Formato `.fenixpack` (ZIP) con:

```
manifest.json     id, version de esquema, catedra, alcance, fecha, hash, firma
estructura.json   unidades → bolillas → temas
material.json     citas con anclaje (documento, hash, página, rango), guías, flashcards
assets/           opcional: audio, imágenes propias
```

Reglas:

- **No contiene material original de la cátedra.** Solo el derivado producido por la creadora.
- `schemaVersion` permite que App 2 importe paquetes más viejos que la app.
- Cada pedido guarda la versión de esquema y el `pricingVersion` usado.
- La importación es **transaccional**: si falla, no deja el aula a medias.

### 2.7 Precios

- Administrados desde App 1, no desde la web.
- Estructura versionada con vigencia (`vigenteDesde`/`vigenteHasta`), promociones por fecha (exámenes/receso), precio por cátedra, y más adelante por unidad/bolilla/tema, por documento, recargo OCR y urgencia.
- **Precio de lanzamiento:** ARS 3.000 por cátedra completa, por tiempo limitado, para traer clientes. Se sube después.
- Cada pedido guarda una **foto** del precio aplicado: los cambios no alteran pedidos ya emitidos.
- La web muestra **estimado**; App 1 confirma el **final**.

### 2.8 Legal y privacidad

- El paquete no redistribuye originales.
- La web exige declaración de derecho a compartir el material para el servicio.
- El material recibido se elimina a los X días de entregado el paquete, no se publica y no se reutiliza para otro cliente.
- Las citas del original son breves y con fuente.
- Los términos y la política de borrado se publican antes de la primera venta.

### 2.9 Regla de release: nada de maqueta visible

> **Toda pantalla visible funciona de punta a punta con datos reales y persiste. Lo que no está terminado se oculta con un flag; no se muestra vacío ni con botones que no hacen nada.**

Consecuencia: P-05b, P-06, P-07/P-08, el export de P-09 y P-10 no se publican como están. Se terminan o se ocultan.

### 2.10 Secuencia

```
Etapa 0  Deuda P0 + split de módulos + contrato del Paquete Fénix
Etapa 1  App 1 completa + importador mínimo (App 2 lector) para verificar
Etapa 2  App 2 completa (aulas, salas, chat, FSRS, tareas, investigación)
Etapa 3  Web (catálogo + cotizador + WhatsApp)
Etapa 4  Release (firma, canal de actualización, legales)
```

El importador mínimo vive en la Etapa 1 porque sin un consumidor no se puede verificar que el paquete exportado sirva.

### 2.11 LSA

El motor LSA 2.5D, el comando de voz asociado y sus pruebas **se eliminan**. No aportan al objetivo del producto y sumaban mantenimiento. Se retiran también los enganches cosméticos muertos (estado, parámetros y botones sin acción).

## 3. Consecuencias

### 3.1 Módulos

| Módulo | P1 Taller | P2 Aula |
|---|---|---|
| `:core:document-engine` (PDFBox, ML Kit) | sí | **no** |
| `:feature:processor` (P-05…P-06) | sí | no |
| `:feature:pricing` (nuevo) | sí | no |
| `:core:pack` (nuevo) | exporta | importa |
| `:core:database`, `:domain`, `:core:designsystem`, `:core:network-ai`, `:core:security-vault` | sí | sí |
| `:feature:classrooms`, `:feature:fenix-docs`, `:feature:community` | revisión | uso |

- `:core:pack` y el cálculo de precios deben ser **Kotlin puro**, sin Android, para permitir una CLI de escritorio cuando exista la computadora.
- El motor documental sí depende de Android; una automatización de escritorio requerirá un segundo adaptador (PDFBox desktop + OCR), no previsto ahora.

### 3.2 Distribución

- App 2 y la web se distribuyen por **Cloudflare Pages/Workers + R2**. No se publica en Google Play en esta etapa.
- App 2 debe incluir verificación de versión (`version.json`) y una guía de instalación de APK.
- La keystore de release se respalda fuera del repo; perderla impide actualizar la app.
- Límites verificados: 100 MB por request en plan gratuito, 10 GB de R2 gratis, `targetSdk 36`.

### 3.3 Riesgos aceptados

- **Piratería:** el paquete es un archivo y se puede reenviar. Se acepta en v1; se mitiga con precio bajo, marca de comprador y actualizaciones.
- **Operación manual:** el cobro por alias y la entrega por WhatsApp no escalan solos. Se acepta hasta validar demanda.
- **Tiempo de producción:** cada paquete es artesanal. El precio debe reflejarlo.
- **Copyright:** el derivado es defendible; el intake de material ajeno exige consentimiento, borrado y no publicación.

## 4. Alternativas descartadas

| Alternativa | Por qué no |
|---|---|
| Revivir la PWA | Navegación rota, backend abandonado, claves en texto plano, TWA exige hosting con `assetlinks` |
| Híbrido WebView | +73% RAM, +106% CPU, muerte del Renderer en 4 GB, puentes propios para SAF/OCR/PDF/Keystore |
| Una sola app con "modo creador" | Filtra el motor al cliente, APK enorme, no separa responsabilidades ni el riesgo legal |
| Play Store en v1 | Cobro de bienes digitales por fuera choca con las reglas; fricción innecesaria antes de validar |

## 5. Deudas registradas

- `pauseReading`/`resumeReading` del TTS: hoy `resume` reinicia en vez de continuar. Queda documentado en el test y pendiente.
- `PdfBoxRuntime.kt` debe quedar versionado (causa raíz de que todos los PDF fallaran).
- `targetSdk 36` ya aplicado; `compileSdk 37`.
- Falta release firmado, CI y pruebas instrumentadas mínimas (bóveda, Room, arranque).
- El paquete y el pricing aún no existen en código.

## 6. Criterios de aceptación por etapa

| Etapa | Criterio |
|---|---|
| 0 | Build verde, `targetSdk 36`, `:core:pack` con contrato documentado y tests, sin código LSA |
| 1 | Un pedido real recorre App 1 de punta a punta y produce un paquete que el importador mínimo abre y muestra |
| 2 | App 2 arma aulas/salas desde paquete, persiste, permite tareas y chat con fuentes etiquetadas |
| 3 | La web calcula un estimado desde `pricing.json`, genera código de pedido y abre WhatsApp |
| 4 | APK firmado, versión publicada, términos y política de borrado online |
