/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-01 00:35:00 -03:00
 * ARCHIVO: app/src/student/kotlin/com/fenix/studio/navigation/CreatorNavGraph.kt
 * ================================================================================
 */

package com.fenix.studio.navigation

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import com.fenix.studio.edition.CreatorSessionHandle

/**
 * Edición `student`: no registra ninguna ruta de procesamiento.
 *
 * La app del cliente importa aulas ya procesadas; no puede generar nuevas.
 */
@Suppress("UNUSED_PARAMETER")
fun NavGraphBuilder.creatorRoutes(
    navController: NavHostController,
    session: CreatorSessionHandle?,
) = Unit
