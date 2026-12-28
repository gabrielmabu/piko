package piko.nucleo

import kotlin.test.Test
import kotlin.test.assertEquals

class VozesTeste {
    private fun voz(nome: String, brasileira: Boolean = true, instalada: Boolean = true) = VozDoCelular(nome, brasileira, nome.endsWith("network"), instalada)

    @Test
    fun `so as brasileiras instaladas, e as do celular antes`() {
        val lista = listOf(
            voz("pt-br-x-b-network"), voz("pt-br-x-b-local"), voz("pt-br-x-a-local"), voz("pt-BR-language"), voz("pt-pt-x-c-local", brasileira = false),
            voz("pt-br-x-d-local", instalada = false),
        )
        assertEquals(
            listOf("pt-br-x-a-local" to "Voz 1", "pt-br-x-b-local" to "Voz 2", "pt-br-x-b-network" to "Voz 2, pela internet"),
            vozesParaEscolher(lista).map { (voz, nome) -> voz.nome to nome },
        )
    }

    @Test
    fun `sem outra, a padrao serve`() {
        assertEquals(listOf("Voz 1"), vozesParaEscolher(listOf(voz("pt-BR-language"))).map { it.second })
        assertEquals(emptyList(), vozesParaEscolher(emptyList()))
    }
}
