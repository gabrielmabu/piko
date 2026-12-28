package piko.nucleo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioRecebidoTeste {
    private val chegou = 1_000_000L

    private fun n(texto: String = "🎤 Mensagem de voz (0:05)", quando: Long = chegou) =
        Notificacao(App("WhatsApp", "com.whatsapp"), "Bia", listOf("Oi", texto), true, "chave", quando = quando)

    private fun audio(nome: String, depois: Long, segundos: Int) = AudioGuardado(nome, chegou + depois, segundos)

    private fun qual(vararg guardados: AudioGuardado, n: Notificacao = n(), usados: Set<String> = emptySet(), outros: List<Int?> = emptyList()) =
        qualAudio(n, guardados.toList(), usados, outros)?.caminho

    @Test
    fun `le a duracao que a notificacao diz`() {
        assertEquals(5, duracao(n()))
        assertEquals(83, duracao(n("Voice message (1:23)")))
        assertNull(duracao(n("Áudio")))
    }

    @Test
    fun `e o que chegou agora e tem a mesma duracao`() {
        assertEquals("a", qual(audio("a", 2_000, 5), audio("velho", -60_000, 5), audio("outro", 3_000, 12)))
        assertEquals("a", qual(audio("a", 1_000, 6)), "o aplicativo arredonda")
        assertEquals("b", qual(audio("a", 1_000, 5), audio("b", 9_000, 5), usados = setOf("a")))
    }

    @Test
    fun `na duvida, nenhum`() {
        assertNull(qual(audio("a", 2_000, 5), audio("b", 3_000, 5)))
        assertNull(qual(audio("outro", 3_000, 12)), "o dela ainda não baixou")
        assertNull(qual(audio("a", 2_000, 0)), "não sei quanto dura")
        assertNull(qual(audio("a", 2_000, 5), n = n(quando = 0)))
        assertNull(qual())
        assertNull(qual(audio("a", 2_000, 5), outros = listOf(6)), "pode ser o do outro")
        assertNull(qual(audio("a", 2_000, 5), outros = listOf(null)))
        assertEquals("a", qual(audio("a", 2_000, 5), outros = listOf(20)))
    }

    @Test
    fun `sem a duracao, so vale o unico que chegou logo`() {
        val semDuracao = n("Áudio")
        assertEquals("a", qual(audio("a", 2_000, 5), n = semDuracao))
        assertNull(qual(audio("a", 2_000, 5), n = semDuracao, outros = listOf(9)))
        assertNull(qual(audio("a", 2_000, 5), audio("b", 3_000, 9), n = semDuracao))
        assertNull(qual(audio("a", 90_000, 5), n = semDuracao))
    }

    @Test
    fun `junta os audios de antes, se da para saber qual e qual`() {
        val um = "🎤 Mensagem de voz (0:09)"
        val dois = "🎤 Mensagem de voz (0:05)"
        fun textos(vararg t: String) = comOsDeAntes(Notificacao(App("WhatsApp", "com.whatsapp"), "Bia", t.toList(), true, "chave"), mapOf(um to "a festa mudou", dois to "outra coisa")).textos
        assertEquals(listOf("a festa mudou", dois), textos(um, dois))
        assertEquals(listOf(um, um, dois), textos(um, um, dois))
        assertEquals(listOf(dois, dois), textos(dois, dois))
    }

    @Test
    fun `ela pede para ouvir o original`() {
        for (dito in listOf("ouvir", "toca o áudio", "Piko, toca o áudio", "quero ouvir", "deixa eu ouvir o áudio")) assertTrue(querOuvir(dito), dito)
        for (dito in listOf("toca uma música", "responde que vou ouvir", "não", "sim")) assertFalse(querOuvir(dito), dito)
    }
}
