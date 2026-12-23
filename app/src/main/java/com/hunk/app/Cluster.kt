package com.hunk.app

import java.text.Normalizer
import java.util.Locale

/** Punto geográfico simple. */
data class Pt(val lat: Double, val lon: Double)

/** Maniobras y su código de un carácter en el tablero (extraídos de la app oficial). */
enum class Maneuver(val code: Char) {
    TURN_LEFT('I'), TURN_RIGHT('J'), SLIGHT_LEFT('C'), SLIGHT_RIGHT('D'),
    SHARP_LEFT('E'), SHARP_RIGHT('F'), STRAIGHT('G'), MERGE('V'),
    KEEP_LEFT('Z'), KEEP_RIGHT('X'), RAMP_LEFT('K'), RAMP_RIGHT('L'),
    ROUNDABOUT_LEFT('U'), ROUNDABOUT_RIGHT('N'), UTURN_LEFT('O'), UTURN_RIGHT('P'),
    FORK_LEFT('Q'), FORK_RIGHT('R'), ARRIVE('H'), WRONG_ROUTE('B'), FERRY('Y')
}

/**
 * Constructores de mensajes para el tablero. Formato: texto "\n" + tipo + campos + "\n".
 * Ver docs/PROTOCOLO.md.
 */
object Cluster {
    private fun msg(body: String) = ("\n" + body + "\n").toByteArray(Charsets.UTF_8)

    /** Solo ASCII imprimible (sin acentos), máx. [max] caracteres. */
    fun ascii(s: String, max: Int = 17): String {
        val flat = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        return flat.filter { it.code in 32..126 }.trim().take(max)
    }

    /** Relleno de la app oficial: termina en 18 caracteres con "~". */
    private fun p18(s: String) = if (s.length <= 17) s + "~".repeat(18 - s.length) else s

    /** Llamada entrante en tableros estándar. */
    fun incoming(who: String) = msg("2" + ascii(who).ifBlank { "Unknown" })

    /** Llamada entrante en tableros con música (formato "7", estado 1 = timbrando). */
    fun incomingMusic(who: String): ByteArray {
        val f = p18(ascii(who).ifBlank { "Unknown" })
        return msg("7" + f + "1" + "~".repeat(18) + "0" + "~".repeat(6) + "d")
    }

    private fun f20(s: String?): String {
        val a = ascii(s ?: "", 20)
        return if (a.isEmpty()) "Unknown~~~~~~~~~~~~~" else a.padEnd(20, '~')
    }

    /**
     * Música: "9" + título(20) + artista(20) + "0" + sesión(0=hay sesión activa, 1=no) + estado(0=reproduciendo,1=pausa) + "d" + volumen(1)
     * (la app oficial pone 0 en "sesión" cuando encuentra una sesión de música activa)
     */
    fun music(
        title: String?, artist: String?, playing: Boolean, volChar: Char, session: Boolean = true
    ): ByteArray {
        return msg("9" + f20(title) + f20(artist) + "0" + (if (session) "0" else "1") + (if (playing) "0" else "1") + "d" + volChar)
    }

    /** Hora de llamada: "0" + horas(1) + minutos(2) + segundos(2). */
    fun callTime(elapsedSec: Int): String {
        val h = (elapsedSec / 3600) % 10
        val m = (elapsedSec / 60) % 60
        val s = elapsedSec % 60
        return "0%d%02d%02d".format(Locale.US, h, m, s)
    }

    fun callActive(who: String, outgoing: Boolean, elapsedSec: Int, volChar: Char): ByteArray {
        val f = p18(ascii(who).ifBlank { "Unknown" })
        val tail = callTime(elapsedSec) + if (outgoing) 'd' else volChar
        return msg("7" + f + (if (outgoing) "4" else "2") + f + "0" + tail)
    }

    /** Experimental: pantalla de llamada en estado 0 (reposo) con texto en el primer campo, sin timbrar. */
    fun noticeIdle(text: String): ByteArray =
        msg("7" + p18(ascii(text).ifBlank { "~" }) + "0" + "~".repeat(18) + "0" + "~".repeat(6) + "d")

    fun noCall() = msg("7" + "~".repeat(18) + "0" + "~".repeat(18) + "0" + "~".repeat(6) + "d")

    fun missed(n: Int): ByteArray {
        val c = n.coerceIn(0, 99)
        return msg("5" + if (c > 9) "$c" else "0$c")
    }

    fun unread(n: Int) = msg("60" + n.coerceIn(0, 99))

    /** Carácter de volumen (0-100 %) según la app oficial. */
    fun volChar(pct: Int): Char = when (pct) {
        in 1..5 -> 'd'; in 6..10 -> 'e'; in 11..15 -> 'f'; in 16..40 -> 'g'; in 41..50 -> 'h'
        in 51..60 -> 'i'; in 61..70 -> 'j'; in 71..80 -> 'k'; in 81..90 -> 'l'; in 91..95 -> 'm'
        in 96..100 -> 'n'; else -> 'd'
    }

    /**
     * Navegación giro a giro (17 caracteres tras el tipo):
     * "1" + dirección + distancia(5) + unidad + hh + A/P + mm + "M" + salida rotonda(2) + gps(0/1)
     */
    fun nav(
        m: Maneuver, distM: Double, etaHour24: Int, etaMin: Int, exit: Int = 1, gpsLost: Boolean = false,
        music: Boolean = false, street: String = ""
    ): ByteArray {
        val km = distM > 999.0
        val value = if (km) {
            val d = Math.rint(distM / 100.0) / 10.0
            if (d % 1.0 == 0.0) d.toInt().toString() else String.format(Locale.US, "%.1f", d)
        } else distM.coerceAtLeast(0.0).toInt().toString()
        val dist5 = value.padStart(5, '0').take(5)
        val unit = if (km) 'k' else '1'
        val dir = if (distM > 200.0 || km) m.code else m.code.lowercaseChar()
        var hh = etaHour24
        val ap: Char
        if (hh > 12) { hh -= 12; ap = 'P' } else ap = if (hh == 12) 'P' else 'A'
        val hh2 = "%02d".format(Locale.US, hh)
        val mm2 = "%02d".format(Locale.US, etaMin)
        val ex2 = "%02d".format(Locale.US, exit.coerceIn(0, 99))
        val body = if (!music) {
            // Tablero estándar
            "1" + dir + dist5 + unit + hh2 + ap + mm2 + "M" + ex2 + (if (gpsLost) "1" else "0")
        } else {
            // Tablero con música: a/p y m en minúscula + campos extra (la app oficial manda relleno "~")
            "1" + dir + dist5 + unit + hh2 + ap.lowercaseChar() + mm2 + "m" + ex2 +
                    (if (gpsLost) "1" else "0" + "~~~~~" + "~" + "~~~~" + "~" + "04" + ascii(street, 18).padEnd(18, ' '))
        }
        return msg(body)
    }

    /** Fin de viaje / limpiar navegación. */
    fun navDone(music: Boolean = false) = nav(Maneuver.ARRIVE, 0.0, 12, 0, music = music)
}
