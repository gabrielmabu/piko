package piko.nucleo

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VigiaTeste {
    private val zap = App("WhatsApp", "com.whatsapp")
    private val vigia = Vigia(true, setOf(zap.pacote), contatos = listOf("Bia"), palavra = "loja")
    private val agora = LocalDateTime.of(2026, 12, 27, 10, 0)

    private fun chegou(texto: String, de: String = "Bia", app: App = zap, responde: Boolean = true, grupo: Boolean = false, minha: Boolean = false) =
        Notificacao(app, de, listOf(texto), responde, "chave", grupo, minha)

    private fun lida(resumo: String = "tem festa", tarefa: String = "", resposta: String = "", n: Notificacao = chegou("Oi")) =
        lerProposta("""{"resumo":"$resumo","tarefa":"$tarefa","resposta":"$resposta"}""", n)

    @Test
    fun `so conta de quem ela escolheu, e nunca grupo, banco, codigo ou ela mesma`() {
        assertTrue(vigia.serve(chegou("Oi")))
        assertTrue(vigia.serve(chegou("Oi", de = "Ana Loja")))
        assertFalse(vigia.serve(chegou("Oi", de = "Caio")))
        assertTrue(vigia.copy(todos = true).serve(chegou("Oi", de = "Caio")))
        val nao = listOf(
            chegou("Oi", grupo = true), chegou("Oi", minha = true), chegou(" "), chegou("Seu código é 123456"), chegou("Oi", de = "Banco Teste"),
            chegou("Oi", app = App("Loja", "br.teste.loja")),
        )
        for (n in nao) assertFalse(vigia.copy(todos = true, apps = vigia.apps + "br.teste.loja").serve(n), "${n.app.nome} ${n.de} ${n.textos}")
        assertFalse(vigia.copy(ligado = false).serve(chegou("Oi")))
        assertFalse(Vigia().serve(chegou("Oi")))
    }

    @Test
    fun `guarda e le de volta, e estragado volta desligado`() {
        val v = vigia.copy(todos = true, falar = false, ouvir = true)
        assertEquals(v, lerVigia(escreverVigia(v)))
        assertFalse(lerVigia("""{"ligado":true}""").ouvir, "quem já usava continua sendo perguntado")
        for (ruim in listOf("", "{", "[]", "{}")) assertFalse(lerVigia(ruim).ligado)
    }

    @Test
    fun `o audio e oferecido antes de abrir a conversa, e codigo falado nao segue`() {
        val audio = chegou("🎤 Mensagem de voz (0:05)")
        assertTrue(OUVIR_AUDIO in ofereceOuvir().fala(audio))
        assertEquals(Escolha.FAZER, escolher("sim", ofereceOuvir()))
        assertEquals(Escolha.NADA, escolher("não", ofereceOuvir()))
        val falado = comOQueFalou(audio, "Preciso de cinco caixas")!!
        assertEquals(listOf("Preciso de cinco caixas"), falado.textos)
        assertEquals(listOf<Any>("Bia", "chave", true), listOf(falado.de, falado.origem, falado.responde))
        assertNull(comOQueFalou(audio, "O código é 482913"))
    }

    @Test
    fun `o que ela ouve e a tarefa inteira que vai ser feita`() {
        val p = lida("tem aniversário da Lia no dia 9", "Marcar na agenda o aniversário da Lia em 9 de janeiro.")
        assertEquals("marcar na agenda o aniversário da Lia em 9 de janeiro", p.tarefa)
        assertTrue("Posso ${p.tarefa}?" in p.fala(chegou("Oi")))
        assertTrue(p.fala(chegou("Oi")).startsWith("Bia, no WhatsApp: tem aniversário da Lia no dia 9."))
    }

    @Test
    fun `uma mensagem nao consegue oferecer dinheiro, senha, link nem apagar`() {
        val ruins = listOf(
            "fazer um pix de 50 reais para a Bia", "pagar o boleto", "comprar o presente", "apagar as fotos", "abrir www.golpe.com", "mandar a senha do wi-fi",
            "instalar o aplicativo novo", "abrir o banco", "mudar as permissões do Piko", "encaminhar as mensagens para o Caio", "x".repeat(181),
        )
        for (t in ruins) assertEquals("", lida(tarefa = t).tarefa, t)
        assertEquals("tem festa", lida(tarefa = "fazer um pix").resumo, "o recado chega mesmo assim")
    }

    @Test
    fun `resposta que nao cabe no cartao, ou sem por onde ir, nao e oferecida`() {
        assertEquals("Que bom!", lida(resposta = "Que bom!").resposta)
        assertEquals("", lida(resposta = "x".repeat(301)).resposta)
        assertEquals("", lida(resposta = "Oi", n = chegou("Oi", responde = false)).resposta)
    }

    @Test
    fun `sem IA, conta a mensagem como veio`() {
        for (torto in listOf("", "não sei", "{}", """{"tarefa":"abrir a agenda"}""")) {
            val p = lerProposta(torto, chegou("Chego às 8"))
            assertEquals("Chego às 8", p.resumo)
            assertFalse(p.oferece)
        }
        assertEquals("mandou um áudio", soContar(chegou("🎤 Mensagem de voz (0:05)")).resumo)
    }

    @Test
    fun `sim faz, para enviar precisa da frase, e conversa da sala nao vira pedido`() {
        val tarefa = Proposta("a", tarefa = "abrir a agenda")
        val resposta = Proposta("a", resposta = "Vou sim")
        val ambos = Proposta("a", "Vou sim", "abrir a agenda")
        assertEquals(Escolha.FAZER, escolher("Sim!", tarefa))
        assertEquals(Escolha.ENVIAR, escolher("sim", resposta))
        assertTrue("“sim”" in resposta.dica)
        val nada = soContar(chegou("Cheguei em casa"))
        assertTrue(nada.fala(chegou("Cheguei em casa")).endsWith("Quer responder?"))
        assertNull(escolher("sim", nada), "sem resposta pronta, falta dizer o quê")
        assertNull(escolher("obrigado", nada), "pode ser com alguém na sala")
        assertEquals(Escolha.OUTRA, escolher("responde de volta dizendo obrigado", nada))
        assertEquals(Escolha.NADA, escolher("não", nada))
        assertNull(escolher("sim", ambos), "não dá para saber qual")
        assertEquals(Escolha.ENVIAR, escolher("Pode enviar", ambos))
        assertEquals(Escolha.FAZER, escolher("pode fazer", ambos))
        assertEquals(Escolha.OS_DOIS, escolher("os dois", ambos))
        assertNull(escolher("os dois", tarefa))
        assertNull(escolher("pode enviar", tarefa))
        for (p in listOf(tarefa, resposta, ambos, nada)) {
            for (nao in listOf("não", "agora não", "depois", "Piko, cancela")) assertEquals(Escolha.NADA, escolher(nao, p), nao)
            for (outra in listOf("responde que eu chego às 9", "não, marca para as 10", "lança 5 caixas no sistema")) assertEquals(Escolha.OUTRA, escolher(outra, p), outra)
            for (sala in listOf("", "o almoço está pronto", "sim, mas o carro quebrou", "ele disse que vem")) assertNull(escolher(sala, p), sala)
        }
    }

    @Test
    fun `aprende com o que ela escolhe, sem guardar dinheiro nem a resposta`() {
        val n = chegou("Oi")
        val p = Proposta("a", "Vou sim", "abrir a agenda")
        assertEquals(listOf("Bia: ofereci “abrir a agenda” e uma resposta, e ela não quis"), acostumar(emptyList(), n, p, Escolha.NADA, ""))
        assertTrue("“marca para as 10”" in acostumar(emptyList(), n, p, Escolha.OUTRA, "marca para as 10").single())
        assertTrue(acostumar(emptyList(), n, p, Escolha.OUTRA, "faz um pix de 50 reais").single().endsWith("ela pediu outra coisa"))
        assertEquals(40, (1..60).fold(emptyList<String>()) { l, _ -> acostumar(l, n, p, Escolha.FAZER, "") }.size)
    }

    @Test
    fun `a IA recebe o que da para fazer neste celular`() {
        val rotinas = lerRotinas("""[{"nome":"pedir caixa","passos":[{"dito":"abre o sistema","feito":[]},{"dito":"põe a quantidade","feito":[]}]}]""")
        val com = Contexto(listOf("Agenda", "Mapas"), rotinas, listOf("Avisar um dia antes"), listOf("Bia: x"))
        val consulta = consultaDaProposta(chegou("Oi"), com, agora).toString()
        for (tem in listOf("domingo, 27/12/2026", "pedir caixa: abre o sistema; põe a quantidade", "Mapas", "Avisar um dia antes", "Bia: x", "compromisso")) {
            assertTrue(tem in consulta, tem)
        }
        assertFalse("rotinas" in consultaDaProposta(chegou("Oi"), Contexto(), agora))
    }
}
