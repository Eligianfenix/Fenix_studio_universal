/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * ARCHIVO: core/document-engine/src/main/kotlin/com/fenix/studio/core/document/queue/FifoWorkEnqueuer.kt
 * ================================================================================
 */

package com.fenix.studio.core.document.queue

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager

/**
 * Abstracción del encolado FIFO en `WorkManager` (`DT-ALTA-01`).
 *
 * Permite verificar en tests JVM la construcción del request (nombre único de cola,
 * política `APPEND_OR_REPLACE` e `InputData`) sin invocar el `WorkManager` real.
 */
fun interface FifoWorkEnqueuer {
    fun enqueueUniqueWork(
        uniqueWorkName: String,
        existingWorkPolicy: ExistingWorkPolicy,
        request: OneTimeWorkRequest,
    )
}

/**
 * Implementación productiva respaldada por `WorkManager` del dispositivo.
 * Se debe inyectar el `applicationContext` (Hilt `@ApplicationContext`) al construirlo.
 */
class WorkManagerFifoEnqueuer(
    private val applicationContext: Context,
) : FifoWorkEnqueuer {
    override fun enqueueUniqueWork(
        uniqueWorkName: String,
        existingWorkPolicy: ExistingWorkPolicy,
        request: OneTimeWorkRequest,
    ) {
        WorkManager.getInstance(applicationContext).enqueueUniqueWork(
            uniqueWorkName,
            existingWorkPolicy,
            request,
        )
    }
}
