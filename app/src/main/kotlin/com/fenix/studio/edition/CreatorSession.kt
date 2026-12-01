/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 00:30:00 -03:00
 * ARCHIVO: app/src/main/kotlin/com/fenix/studio/edition/CreatorSession.kt
 * ================================================================================
 */

package com.fenix.studio.edition

/**
 * Marcador de la sesión de procesamiento.
 *
 * La edición `creator` la implementa con sus ViewModels; la edición `student`
 * devuelve `null`. El `NavHost` compartido no conoce los tipos del procesador.
 */
interface CreatorSessionHandle
