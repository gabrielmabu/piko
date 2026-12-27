package piko.celular

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import java.time.LocalDateTime

/** A primeira tela do Piko: o que falta, e uma linha para cada assunto, com o estado ao lado. O resto fica dentro de cada um. */
class InicioActivity : Pagina() {
    private lateinit var config: Config

    override fun onCreate(guardado: Bundle?) {
        super.onCreate(guardado)
        config = Config(this)
        config.atualizarDolar()
        Atualiza.marcar(this)
    }

    private fun assunto(qual: Assunto): () -> Unit = { abrir(AssuntoActivity::class.java, qual.name) }

    override fun montar() {
        val faltas = faltas()
        cabecalho(faltas.isEmpty())
        faltas.firstOrNull()?.let { (nome, para, botao) ->
            val depois = faltas.size - 1
            etapa(nome, para + if (depois > 0) " Depois, ${if (depois == 1) "falta mais 1 passo" else "faltam mais $depois passos"}." else "", true, botao)
        }
        val escuta = OuvinteServico.permitido(this)
        grupo("Mensagens") {
            val v = config.vigia
            when {
                !v.ligado -> linha("Me contar o que chega", "desligado", faz = parte(AtendenteActivity.CONTAR))
                !escuta -> linha("Me contar o que chega", "falta permitir", Tom.FALTA, faz = parte(AtendenteActivity.CONTAR))
                !Atende.pensa(config) -> linha("Me contar o que chega", "falta 1 passo", Tom.FALTA, faz = parte(AtendenteActivity.CONTAR))
                else -> linha("Me contar o que chega", "ligado", Tom.LIGADO, faz = parte(AtendenteActivity.CONTAR))
            }
            val atende = config.escopo.pronto
            linha("Atendente", if (atende && (!escuta || !Atende.pensa(config))) "falta 1 passo" else if (atende) "ligado" else "desligado", if (!atende) Tom.NEUTRO else if (escuta && Atende.pensa(config)) Tom.LIGADO else Tom.FALTA, faz = parte(AtendenteActivity.ATENDER))
            val recado = config.recado.vale(LocalDateTime.now())
            linha("Recado de ausência", if (recado) "ligado" else "desligado", if (recado) Tom.LIGADO else Tom.NEUTRO, faz = parte(AtendenteActivity.RECADO))
        }
        grupo("Tarefas") {
            linha("Rotinas que você ensinou", conta(config.rotinas.size), faz = assunto(Assunto.ROTINAS))
            linha("Agendados", conta(config.agendados.size + config.gatilhos.size), faz = assunto(Assunto.AGENDADOS))
            linha("Exemplos do que pedir", "", faz = assunto(Assunto.EXEMPLOS))
        }
        grupo("Ajustes") {
            linha("Quem pensa", if (config.ia == Config.PLANO) "Claude" else if (config.temIa) AssuntoActivity.nomeDaIa(config) else "falta escolher", if (config.temIa) Tom.NEUTRO else Tom.FALTA, faz = assunto(Assunto.PENSA))
            if (config.ia == Config.PLANO) linha("Conector do Claude", if (config.claudeVeio) "ligado" else "falta ligar", if (config.claudeVeio) Tom.LIGADO else Tom.FALTA) { abrir(ConectorActivity::class.java) }
            linha("Voz e boneco", listOfNotNull("voz".takeIf { config.fala }, "boneco".takeIf { config.boneco }, "nome".takeIf { config.peloNome }).joinToString(", ").ifEmpty { "desligados" }, faz = assunto(Assunto.FALAR))
            linha("Com o seu banco", if (Volta.sozinha(this@InicioActivity)) "volto sozinho" else "você me religa", faz = assunto(Assunto.BANCO))
            linha("Permissões", "", faz = assunto(Assunto.PERMISSOES))
            linha("O que guardei", "", faz = assunto(Assunto.GUARDADO))
            linha("Registro", "", faz = { abrir(RegistroActivity::class.java) })
            val nova = Atualiza.baixada(this@InicioActivity)
            linha("Versão", if (nova.isEmpty()) BuildConfig.VERSION_NAME else "$nova pronta", if (nova.isEmpty()) Tom.NEUTRO else Tom.LIGADO, faz = assunto(Assunto.VERSAO))
        }
        PikoServico.vivo?.let { vivo -> lista.addView(pilula("Desligar o Piko", forte = false).apply { setOnClickListener { vivo.desligar() } }, embaixo(20)) }
    }

    private fun parte(qual: String): () -> Unit = { abrir(AtendenteActivity::class.java, qual) }

    private fun conta(n: Int) = if (n == 0) "nada ainda" else "$n"

    /** O que impede o Piko de funcionar, na ordem de resolver. Só o primeiro aparece. */
    private fun faltas(): List<Triple<String, String, Pair<String, () -> Unit>>> {
        val plano = config.ia == Config.PLANO
        val preparado = PikoServico.vivo != null && (Volta.sozinha(this) || config.semLiberacao)
        return listOfNotNull(
            Triple("Escolha quem vai pensar", "O Claude com o seu plano é o mais simples.", "Escolher" to { abrir(Intent(this, AssuntoActivity::class.java).putExtra("parte", Assunto.PENSA.name).putExtra("escolher", true)) })
                .takeIf { !plano && !config.temIa },
            Triple(if (Volta.liberada(this)) "Falta me ligar" else "Preparar o celular", "Sem cabo e sem computador.", "Começar" to { abrir(PrepararActivity::class.java) }).takeIf { !preparado },
            Triple("Ligar o Claude a mim", "Uma vez só, um passo por tela.", "Ligar" to { abrir(ConectorActivity::class.java) }).takeIf { plano && !config.temIa },
            Triple("Permitir o microfone", "Para eu ouvir você.", "Permitir" to { pedir(Manifest.permission.RECORD_AUDIO) }).takeIf { !tem(Manifest.permission.RECORD_AUDIO) },
        )
    }

    private fun cabecalho(pronto: Boolean) {
        val topo = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        topo.addView(Mascote(this).apply { estado = Mascote.Estado.REPOUSO; contentDescription = null }, LinearLayout.LayoutParams(dp(68), dp(68)))
        val fala = when {
            !pronto -> "Oi! Eu sou o Piko. Vamos me ligar?"
            config.boneco && (config.ia != Config.PLANO || config.tarefa.pronta) -> "Tudo pronto. Toque no boneco e fale."
            config.peloNome -> "Tudo pronto. Diga “Piko” e o que precisa."
            config.ia == Config.PLANO -> "Tudo pronto. Peça na conversa com o Claude."
            else -> "Tudo pronto. Para falar comigo, mostre o boneco."
        }
        topo.addView(texto(fala, 20f, forte = true), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        lista.addView(topo)
    }
}
