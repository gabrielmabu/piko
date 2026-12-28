package piko.nucleo

/** Uma voz que o Android oferece. A que precisa de internet manda para fora do celular o texto que vai falar. */
data class VozDoCelular(val nome: String, val brasileira: Boolean, val internet: Boolean, val instalada: Boolean)

private val ONDE_RODA = Regex("-(?:local|network)$")

/** As vozes para a pessoa escolher, com um nome que se entende: o do Android é um código. As que rodam no celular vêm antes. */
fun vozesParaEscolher(vozes: Collection<VozDoCelular>): List<Pair<VozDoCelular, String>> {
    val servem = vozes.filter { it.brasileira && it.instalada }.distinctBy { it.nome }.sortedBy { it.nome }
    // “-language” é só um apelido da voz padrão.
    val escolhas = servem.filterNot { it.nome.endsWith("-language") }.ifEmpty { servem }
    val quem = escolhas.map { it.nome.replace(ONDE_RODA, "") }.distinct()
    return escolhas.sortedBy { it.internet }.map { it to "Voz ${quem.indexOf(it.nome.replace(ONDE_RODA, "")) + 1}" + if (it.internet) ", pela internet" else "" }
}
