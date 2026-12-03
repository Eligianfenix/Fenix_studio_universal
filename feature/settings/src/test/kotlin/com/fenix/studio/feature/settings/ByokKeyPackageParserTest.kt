/*
 * ================================================================================
 * PROYECTO: FÉNIX STUDIO — PLATAFORMA DE ACCESIBILIDAD Y PROCESAMIENTO ACADÉMICO
 * PROPIEDAD INTELECTUAL Y AUTORÍA ORIGINAL: Eli Gian Cortez Leonardi
 * LOCALIDAD: San Juan, Argentina
 * FECHA Y HORA: 2026-12-02 23:35:00 -03:00
 * ARCHIVO: feature/settings/src/test/kotlin/com/fenix/studio/feature/settings/ByokKeyPackageParserTest.kt
 * ================================================================================
 */

package com.fenix.studio.feature.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ByokKeyPackageParserTest {

    @Test
    fun `lee el formato plano con una clave por proveedor`() {
        val result = ByokKeyPackageParser.parse(
            """{"gemini":"AIza-clave-valida-123456","groq":"gsk_clave_valida_123456"}""",
        )

        assertNull(result.error)
        assertEquals(2, result.keys.size)
        assertEquals("gemini", result.keys[0].providerId)
        assertEquals("AIza-clave-valida-123456", result.keys[0].apiKey)
        assertNull(result.keys[0].label)
    }

    @Test
    fun `lee el formato anidado api_key y la etiqueta de la cuenta`() {
        val result = ByokKeyPackageParser.parse(
            """{"gemini":{"api_key":"AIza-clave-valida-123456","label":"uno@gmail.com"},"cohere":{"apiKey":"cohere_key_123456"}}""",
        )

        assertNull(result.error)
        assertEquals(2, result.keys.size)
        val gemini = result.keys.first { it.providerId == "gemini" }
        assertEquals("AIza-clave-valida-123456", gemini.apiKey)
        assertEquals("uno@gmail.com", gemini.label)
        assertNull(result.keys.first { it.providerId == "cohere" }.label)
    }

    @Test
    fun `acepta el envoltorio keys y normaliza el id del proveedor`() {
        val result = ByokKeyPackageParser.parse(
            """{"version":1,"keys":{"  Gemini ":"AIza-clave-valida-123456"}}""",
        )

        assertNull(result.error)
        assertEquals(1, result.keys.size)
        assertEquals("gemini", result.keys[0].providerId)
    }

    @Test
    fun `lee el paquete v2 con varias cuentas y proveedores personalizados`() {
        val result = ByokKeyPackageParser.parse(
            """
            {
              "version": 2,
              "providers": [
                {"id":"mi_api","name":"Mi API","base_url":"https://api.mi-api.com/v1","model":"modelo-x","ring":3}
              ],
              "keys": [
                {"provider":"gemini","label":"uno@gmail.com","api_key":"AIza-clave-uno-123456"},
                {"provider":"gemini","label":"dos@gmail.com","api_key":"AIza-clave-dos-123456"},
                {"provider":"gemini","label":"tres@gmail.com","api_key":"AIza-clave-tres-123456"},
                {"provider":"mi_api","label":"cuatro@gmail.com","api_key":"miapi-clave-123456"}
              ]
            }
            """.trimIndent(),
        )

        assertNull(result.error)
        assertEquals(4, result.keys.size)
        assertEquals(3, result.keys.count { it.providerId == "gemini" })
        assertEquals("dos@gmail.com", result.keys.first { it.label == "dos@gmail.com" }.label)
        assertEquals(1, result.customProviders.size)
        val custom = result.customProviders[0]
        assertEquals("mi_api", custom.id)
        assertEquals("Mi API", custom.displayName)
        assertEquals("https://api.mi-api.com/v1", custom.baseUrl)
        assertEquals("modelo-x", custom.defaultModelId)
        assertEquals(3, custom.ring)
    }

    @Test
    fun `un proveedor personalizado sin https o con id del catalogo se rechaza`() {
        val result = ByokKeyPackageParser.parse(
            """
            {
              "version": 2,
              "providers": [
                {"id":"inseguro","base_url":"http://api.x.com/v1"},
                {"id":"gemini","base_url":"https://api.x.com/v1"},
                {"id":"mal id!","base_url":"https://api.x.com/v1"}
              ],
              "keys": [{"provider":"gemini","api_key":"AIza-clave-valida-123456"}]
            }
            """.trimIndent(),
        )

        assertNull(result.error)
        assertTrue(result.customProviders.isEmpty())
        assertEquals(3, result.rejected.size)
        assertTrue(result.rejected.any { it.contains("https") })
        assertTrue(result.rejected.any { it.contains("catálogo") })
        assertEquals(1, result.keys.size)
    }

    @Test
    fun `un proveedor personalizado sin modelo se rechaza`() {
        val result = ByokKeyPackageParser.parse(
            """
            {
              "version": 2,
              "providers": [{"id":"sin_modelo","base_url":"https://api.x.com/v1"}],
              "keys": [{"provider":"gemini","api_key":"AIza-clave-valida-123456"}]
            }
            """.trimIndent(),
        )

        assertNull(result.error)
        assertTrue(result.customProviders.isEmpty())
        assertTrue(result.rejected.any { it.contains("model") })
    }

    @Test
    fun `dos claves del mismo proveedor con etiquetas distintas conviven`() {
        val result = ByokKeyPackageParser.parse(
            """
            {"keys":[
              {"provider":"gemini","label":"uno@gmail.com","api_key":"AIza-clave-uno-123456"},
              {"provider":"gemini","label":"dos@gmail.com","api_key":"AIza-clave-dos-123456"}
            ]}
            """.trimIndent(),
        )

        assertNull(result.error)
        assertEquals(2, result.keys.size)
        assertEquals(setOf("uno@gmail.com", "dos@gmail.com"), result.keys.map { it.label }.toSet())
    }

    @Test
    fun `la misma etiqueta repetida conserva la ultima clave`() {
        val result = ByokKeyPackageParser.parse(
            """
            {"keys":[
              {"provider":"gemini","label":"uno@gmail.com","api_key":"AIza-primera-111111"},
              {"provider":"gemini","label":"uno@gmail.com","api_key":"AIza-segunda-222222"}
            ]}
            """.trimIndent(),
        )

        assertNull(result.error)
        assertEquals(1, result.keys.size)
        assertEquals("AIza-segunda-222222", result.keys[0].apiKey)
    }

    @Test
    fun `acepta claves de un proveedor personalizado ya registrado`() {
        val result = ByokKeyPackageParser.parse(
            """{"keys":[{"provider":"mi_api","api_key":"miapi-clave-123456"}]}""",
            knownProviderIds = setOf("mi_api"),
        )

        assertNull(result.error)
        assertEquals(1, result.keys.size)
        assertEquals("mi_api", result.keys[0].providerId)
    }

    @Test
    fun `rechaza proveedores desconocidos y claves invalidas sin filtrar el valor`() {
        val result = ByokKeyPackageParser.parse(
            """{"inventado":"clave-cualquiera-123","gemini":"","groq":"corta","cohere":"tiene espacio adentro"}""",
        )

        assertNotNull(result.error)
        assertTrue(result.keys.isEmpty())
        assertEquals(4, result.rejected.size)
        assertTrue(result.rejected.any { it.contains("inventado") })
        assertTrue(result.rejected.any { it.contains("longitud") })
        assertTrue(result.rejected.any { it.contains("espacios") })
        assertFalse(result.rejected.joinToString(" ").contains("tiene espacio adentro"))
    }

    @Test
    fun `un archivo vacio o con JSON invalido devuelve error explicito`() {
        assertNotNull(ByokKeyPackageParser.parse("   ").error)
        assertNotNull(ByokKeyPackageParser.parse("{no es json").error)
        assertNotNull(ByokKeyPackageParser.parse("[1,2,3]").error)
        assertNotNull(ByokKeyPackageParser.parse("""{"gemini":{"otro":"x"}}""").error)
    }

    @Test
    fun `toString de una clave parseada no expone el secreto`() {
        val parsed = ParsedByokKey("gemini", "AIza-secreto-que-no-debe-salir", "uno@gmail.com")

        assertFalse(parsed.toString().contains("AIza-secreto"))
        assertTrue(parsed.toString().contains("uno@gmail.com"))
    }
}
