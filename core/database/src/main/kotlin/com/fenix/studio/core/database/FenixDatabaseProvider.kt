/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 00:00:00 -03:00
 * ARCHIVO: core/database/src/main/kotlin/com/fenix/studio/core/database/FenixDatabaseProvider.kt
 * ================================================================================
 */

package com.fenix.studio.core.database

import android.content.Context
import androidx.room.Room

/**
 * Única vía de construcción de la base relacional `fenix_studio.db`.
 *
 * Centraliza el `Room.databaseBuilder` (mismo nombre de archivo y las mismas migraciones
 * explícitas `FenixDatabase.MIGRATION_1_2` y `MIGRATION_2_3`) para que **no exista más de
 * una instancia por proceso**, ya sea que la pida el grafo Hilt (`FenixDatabaseModule`) o
 * un componente construido a mano fuera de Hilt (el `PreIngestionViewModel` de
 * `:feature:processor`, que se crea con `persistent(context)` y no participa del contenedor).
 *
 * Doble-chequeo + `@Volatile`: en el caso raro de dos hilos compitiendo, solo uno abre Room;
 * el otro recibe la misma instancia ya creada. La base se cierra con el proceso (Room la
 * mantiene viva mientras haya referencias); no hay `close()` manual porque la misma
 * instancia se comparte con Hilt y un cierre prematuro rompería a los DAOs.
 */
object FenixDatabaseProvider {

    @Volatile
    private var instance: FenixDatabase? = null

    /** Devuelve la instancia única de [FenixDatabase] para [context]. */
    fun get(context: Context): FenixDatabase =
        instance ?: synchronized(this) {
            instance ?: build(context).also { instance = it }
        }

    private fun build(context: Context): FenixDatabase =
        Room.databaseBuilder(context.applicationContext, FenixDatabase::class.java, "fenix_studio.db")
            .addMigrations(FenixDatabase.MIGRATION_1_2, FenixDatabase.MIGRATION_2_3)
            .build()
}
