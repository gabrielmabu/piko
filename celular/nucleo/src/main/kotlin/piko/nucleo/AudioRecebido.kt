package piko.nucleo

/** Um áudio que o aplicativo de conversa guardou neste celular. `segundos` é 0 se não deu para saber. */
data class AudioGuardado(val caminho: String, val quando: Long, val segundos: Int)

private val DURACAO = Regex("\\b(\\d{1,3}):(\\d{2})\\b")
private const val RELOGIOS = 5_000L // o relógio de quem mandou e o deste celular não batem no segundo
private const val LOGO = 30_000L

/** Quanto dura o áudio, como a notificação diz: “Mensagem de voz (0:05)”. */
fun duracao(n: Notificacao): Int? = n.textos.lastOrNull()?.let { DURACAO.findAll(it).lastOrNull() }?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }

/**
 * Qual arquivo é o áudio desta notificação, ou null. O arquivo não diz de quem é, e contar a fala de um como se fosse de outro é pior do que
 * não contar: na dúvida entre dois, nenhum. `outros` é quanto duram
 * os que chegaram há pouco em outras conversas, ou null onde a notificação não diz.
 */
fun qualAudio(n: Notificacao, guardados: List<AudioGuardado>, usados: Set<String>, outros: List<Int?>): AudioGuardado? {
    if (n.quando <= 0) return null
    val novos = guardados.filter { it.quando >= n.quando - RELOGIOS && it.caminho !in usados }
    val dura = duracao(n) ?: return novos.singleOrNull()?.takeIf { outros.isEmpty() && it.quando <= n.quando + LOGO }
    if (outros.any { it == null || it in dura - 1..dura + 1 }) return null // o que está aqui pode ser o do outro, e o dela ainda não ter baixado
    return novos.filter { it.segundos in dura - 1..dura + 1 }.singleOrNull()
}

private val TOCA = Regex("^(?:(?:quero|deixa eu|deixa|pode|sim|me deixa) )?(?:ouvir|escutar|toca|tocar|toque|reproduz|reproduzir|reproduza)(?: (?:o|esse|este))?(?: (?:audio|som))?(?: (?:dele|dela|de novo))?$")

/** Depois de eu contar um áudio, ela pediu para ouvir o original? */
fun querOuvir(texto: String) = TOCA.matches(semNome(texto))

/**
 * A mesma mensagem, com o que já ouvi dos áudios que vieram antes do último: quem manda três seguidos conta uma história só. Se dois áudios
 * aparecem iguais na notificação, não sei qual é qual, e deixo como veio.
 */
fun comOsDeAntes(audio: Notificacao, ouvidos: Map<String, String>): Notificacao {
    val antes = audio.textos.dropLast(1)
    val textos = antes.map { t -> ouvidos[t]?.takeIf { audio.textos.count { outro -> outro == t } == 1 } ?: t } + audio.textos.takeLast(1)
    return Notificacao(audio.app, audio.de, textos, audio.responde, audio.origem, audio.grupo, audio.minha, audio.quando)
}
