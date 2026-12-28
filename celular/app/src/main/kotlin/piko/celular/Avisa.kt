package piko.celular

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import piko.nucleo.Contexto
import piko.nucleo.Escolha
import piko.nucleo.Notificacao
import piko.nucleo.Proposta
import piko.nucleo.acostumar
import piko.nucleo.atende
import piko.nucleo.cartaoDaResposta
import piko.nucleo.eAudio
import piko.nucleo.ecoa
import piko.nucleo.OUVIR_AUDIO
import piko.nucleo.comOQueFalou
import piko.nucleo.comOsDeAntes
import piko.nucleo.lerProposta
import piko.nucleo.ofereceOuvir
import piko.nucleo.numaLinha
import piko.nucleo.proposta
import piko.nucleo.propostaDoPlano
import piko.nucleo.soContar
import piko.nucleo.sobreAMensagem
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

/**
 * Conta a mensagem que chegou e oferece o próximo passo, em voz alta e num aviso. A IA que lê a mensagem não recebe ferramenta nenhuma: ela
 * só propõe. Com o sim da pessoa, a resposta vai pela notificação, ou a tarefa começa como um pedido dela.
 */
object Avisa {
    private const val CANAL = "mensagens"
    private const val AVISO = 901
    private const val JUNTAR = 4_000L // quem escreve em pedaços termina de falar
    private const val VELHA = 10 * 60_000L // religado, o Android me mostra de novo o que já estava lá
    private const val INSISTIR = 120_000L // a tela pode estar ocupada: depois disso, fica só o aviso
    private const val POR_HORA = 40 // um grupo de amigos animados não pode gastar a IA toda

    private class Espera(val n: Notificacao, val p: Proposta, val som: File?)

    private val principal = Handler(Looper.getMainLooper())
    private val fila = Executors.newSingleThreadExecutor()

    // Tudo isto só na linha principal.
    private val chegando = mutableMapOf<String, Runnable>()
    private val vistas = mutableMapOf<String, List<String>>()
    private val mandadas = mutableMapOf<String, String>()
    private val esperas = mutableMapOf<String, Espera>()
    private val perguntas = mutableListOf<Long>()
    private val ouvidos = mutableMapOf<String, MutableMap<String, String>>() // o que já ouvi em cada conversa, enquanto a notificação está lá
    private val ouvindo = mutableSetOf<String>() // abrir a conversa para o áudio também tira a notificação

    fun chegou(contexto: Context, n: Notificacao) {
        val marca = n.origem.toString()
        principal.post {
            if (vistas[marca] == n.textos && !n.minha) return@post
            chegando.remove(marca)?.let(principal::removeCallbacks)
            largar(contexto, marca) // outra mensagem, ou ela já respondeu: o que ofereci não serve mais
            vistas[marca] = n.textos
            if (vistas.size > 200) vistas.remove(vistas.keys.first())
            if (ecoa(n, mandadas[marca]) || !serve(contexto, n)) return@post
            if (n.quando > 0 && System.currentTimeMillis() - n.quando > VELHA) return@post
            val depois = Runnable {
                chegando.remove(marca)
                if (!serve(contexto, n)) return@Runnable
                if (eAudio(n)) doArquivo(contexto, marca, n) else pensar(contexto, marca, n, n)
            }
            chegando[marca] = depois
            principal.postDelayed(depois, JUNTAR)
        }
    }

    /** Quem o atendente ou o recado já atende não é contado duas vezes. */
    private fun serve(contexto: Context, n: Notificacao): Boolean {
        val config = Config(contexto)
        return config.vigia.serve(n) && !atende(config.escopo, n) && !config.recado.vale(LocalDateTime.now())
    }

    /** A notificação saiu: a pessoa abriu a conversa, ou a dispensou. */
    fun saiu(contexto: Context, chave: String) {
        principal.post {
            if (chave in ouvindo) return@post
            chegando.remove(chave)?.let(principal::removeCallbacks)
            vistas.remove(chave)
            ouvidos.remove(chave)
            largar(contexto, chave)
        }
    }

    private fun largar(contexto: Context, marca: String) {
        val era = esperas.remove(marca) ?: return
        PikoServico.vivo?.atendimento?.esquecerOferta(era.p)
        avisos(contexto).cancel(marca, AVISO)
    }

    /** O áudio direto do arquivo, sem mexer na tela. Se não dá, o jeito é abrir a conversa. */
    private fun doArquivo(contexto: Context, marca: String, audio: Notificacao) = fila.execute {
        val som = try {
            Audios.achar(audio)
        } catch (erro: Audios.SemArquivo) {
            anotar(contexto, audio, "Áudio: ${erro.message}")
            null
        }
        val dito = som?.let { Audios.transcrever(contexto, it) }
        principal.post {
            val falado = dito?.let { comOQueFalou(comOsDeAntes(audio, ouvidos[marca].orEmpty()), it) }
            if (falado != null && marca in vistas) ouvidos.getOrPut(marca) { mutableMapOf() }[audio.textos.last()] = falado.textos.last()
            if (vistas[marca] != audio.textos) return@post
            if (som != null && dito == null) anotar(contexto, audio, "Áudio: achei o arquivo, mas não entendi a fala")
            when {
                falado != null -> pensar(contexto, marca, audio, falado, som)
                dito != null -> contar(contexto, marca, audio, audio, DE_CODIGO, som)
                Config(contexto).vigia.ouvir && PikoServico.vivo?.atendimento?.livre() == true -> ouvir(contexto, marca, audio, som, 0)
                else -> contar(contexto, marca, audio, audio, ofereceOuvir(), som)
            }
        }
    }

    /** `veio` é o que chegou, e `n` é o que foi dito. Só são diferentes num áudio, e `som` é o arquivo dele. */
    private fun pensar(contexto: Context, marca: String, veio: Notificacao, n: Notificacao, som: File? = null) {
        perguntas.removeAll { SystemClock.elapsedRealtime() - it > 3_600_000 }
        val pensa = perguntas.size < POR_HORA
        if (pensa) perguntas += SystemClock.elapsedRealtime()
        fila.execute {
            val p = try {
                if (pensa) perguntar(contexto, n) else null
            } catch (_: RuntimeException) {
                null // sem internet, sem limite ou ocupado: a mensagem ela ouve do mesmo jeito
            } ?: soContar(n)
            principal.post { contar(contexto, marca, veio, n, p, som) }
        }
    }

    private fun contar(contexto: Context, marca: String, veio: Notificacao, n: Notificacao, p: Proposta, som: File? = null) {
        if (vistas[marca] != veio.textos || !serve(contexto, veio)) return
        esperas[marca] = Espera(n, p, som)
        if (p.oferece || eAudio(veio)) mostrar(contexto, marca, n, p, som != null) // o áudio, se eu não puder falar, ela lê
        falar(contexto, marca, p, SystemClock.elapsedRealtime() + INSISTIR)
    }

    /** Transcreve, e o que foi falado segue como uma mensagem escrita. Vindo do sim dela, a tela ainda está se livrando, e eu espero `vezes`. */
    private fun ouvir(contexto: Context, marca: String, audio: Notificacao, som: File?, vezes: Int) {
        val atendimento = PikoServico.vivo?.atendimento
        if (atendimento?.livre() != true && vezes > 0) {
            principal.postDelayed({ ouvir(contexto, marca, audio, som, vezes - 1) }, 1_000)
            return
        }
        ouvindo += marca
        fila.execute {
            val dito = atendimento?.ouvirAudio(audio) { OuvinteServico.abrir(contexto, marca) }
            principal.post {
                principal.postDelayed({ ouvindo -= marca }, 3_000)
                if (dito?.isEmpty() == true) return@post // ela cancelou
                val falado = dito?.let { comOQueFalou(audio, it) }
                when {
                    falado != null -> pensar(contexto, marca, audio, falado, som)
                    dito != null -> contar(contexto, marca, audio, audio, DE_CODIGO, som)
                    else -> contar(contexto, marca, audio, audio, Proposta("mandou um áudio, e não consegui transcrever. Veja se a transcrição está ligada no ${audio.app.nome}"), som)
                }
            }
        }
    }

    private fun perguntar(contexto: Context, n: Notificacao): Proposta? {
        val config = Config(contexto)
        val com = Contexto(Nomes(contexto).todos().map { it.nome }.distinct().sorted().take(120), config.rotinas, config.notas, config.costumes)
        val agora = LocalDateTime.now()
        if (!config.atendePeloPlano) return Atende.ia(config)?.proposta(n, com, agora)
        return PikoServico.vivo?.atendimento?.consultar(propostaDoPlano(n, com, agora))?.let { lerProposta(it, n) }
    }

    /** Espera a tela ficar livre. Bloqueado ou no meio de uma ligação, não falo: a mensagem é dela, e pode haver gente por perto. */
    private fun falar(contexto: Context, marca: String, p: Proposta, ate: Long) {
        val espera = esperas[marca]?.takeIf { it.p === p } ?: return
        if (!Config(contexto).vigia.falar) return
        val foi = PikoServico.vivo?.atendimento?.oferecer(p, p.fala(espera.n), espera.som) { escolha, dito -> escolheu(contexto, marca, p, escolha, dito) } == true
        if (!foi && SystemClock.elapsedRealtime() < ate) principal.postDelayed({ falar(contexto, marca, p, ate) }, 3_000)
    }

    private fun escolheu(contexto: Context, marca: String, p: Proposta, escolha: Escolha, dito: String) {
        val espera = esperas[marca]?.takeIf { it.p === p } ?: return
        val atendimento = PikoServico.vivo?.atendimento
        val faz = when (escolha) {
            Escolha.FAZER, Escolha.OS_DOIS -> p.tarefa
            Escolha.OUTRA -> dito
            else -> ""
        }
        esperas.remove(marca)
        avisos(contexto).cancel(marca, AVISO)
        if (faz == OUVIR_AUDIO && eAudio(espera.n)) return ouvir(contexto, marca, espera.n, espera.som, 10)
        if (!eAudio(espera.n)) Config(contexto).let { it.costumes = acostumar(it.costumes, espera.n, p, escolha, dito) }
        if (escolha == Escolha.ENVIAR || escolha == Escolha.OS_DOIS) {
            val foi = cartaoDaResposta(espera.n, p.resposta) != null && OuvinteServico.responder(contexto, marca, p.resposta)
            if (foi) mandadas[marca] = p.resposta
            anotar(contexto, espera.n, if (foi) "Respondi com o seu sim: ${p.resposta}" else "A resposta não foi")
            if (!foi || faz.isEmpty()) atendimento?.contarQue(if (foi) "Respondi ${espera.n.de}." else "Não consegui responder ${espera.n.de}. Abra a conversa.")
            if (!foi) aviso(contexto, marca, "Não consegui responder ${espera.n.de}", "Abra a conversa para responder.")
        }
        if (faz.isNotEmpty()) comecar(contexto, marca, espera.n, faz, 10)
    }

    /** Vindo do aviso, a tela ainda está desbloqueando, e a resposta de antes ainda está sendo dita. */
    private fun comecar(contexto: Context, marca: String, n: Notificacao, pedido: String, vezes: Int) {
        if (PikoServico.vivo?.atendimento?.fazerSobre(pedido, sobreAMensagem(n)) == true) return
        if (vezes > 0) principal.postDelayed({ comecar(contexto, marca, n, pedido, vezes - 1) }, 1_000)
        else aviso(contexto, marca, "Não comecei", "Eu estava desligado, ou no meio de outra coisa. Peça de novo: $pedido")
    }

    /** O toque da pessoa num botão do aviso, ou o que ela escreveu nele. */
    fun tocou(contexto: Context, acao: String, marca: String, escrito: String) {
        val espera = esperas[marca] ?: return avisos(contexto).cancel(marca, AVISO)
        if (acao == OUVIR) return espera.som?.let { Audios.tocar(contexto, it) } ?: Unit // o aviso fica: ela ainda pode responder
        val escolha = when (acao) {
            FAZER -> Escolha.FAZER.takeIf { espera.p.tarefa.isNotEmpty() }
            ENVIAR -> Escolha.ENVIAR.takeIf { espera.p.resposta.isNotEmpty() }
            OUTRA -> Escolha.OUTRA.takeIf { escrito.isNotEmpty() }
            else -> null
        } ?: return
        PikoServico.vivo?.atendimento?.esquecerOferta(espera.p)
        escolheu(contexto, marca, espera.p, escolha, escrito)
    }

    private fun anotar(contexto: Context, n: Notificacao, oQue: String) = Registro(contexto).guardar(
        "${LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM HH:mm"))}, mensagem\n${n.de}, no ${n.app.nome}\n$oQue",
    )

    private fun avisos(contexto: Context) = contexto.getSystemService(NotificationManager::class.java)

    private fun mostrar(contexto: Context, marca: String, n: Notificacao, p: Proposta, som: Boolean) {
        val linhas = listOfNotNull(p.resumo, p.tarefa.takeIf { it.isNotEmpty() }?.let { "Posso $it?" }, p.resposta.takeIf { it.isNotEmpty() }?.let { "Resposta: $it" })
        val botoes = listOfNotNull(("Ouvir" to OUVIR).takeIf { som }, ("Fazer" to FAZER).takeIf { p.tarefa.isNotEmpty() }, ("Enviar resposta" to ENVIAR).takeIf { p.resposta.isNotEmpty() }, "Outra coisa" to OUTRA)
            .take(3) // o Android não mostra o quarto
        aviso(contexto, marca, "${n.de}, no ${n.app.nome}", linhas.joinToString("\n\n"), botoes)
    }

    private fun aviso(contexto: Context, marca: String, titulo: String, texto: String, botoes: List<Pair<String, String>> = emptyList()) {
        avisos(contexto).createNotificationChannel(NotificationChannel(CANAL, "Mensagens: o que posso fazer", NotificationManager.IMPORTANCE_HIGH))
        val abre = PendingIntent.getActivity(contexto, 1, Intent(contexto, AtendenteActivity::class.java).putExtra("parte", AtendenteActivity.CONTAR), PendingIntent.FLAG_IMMUTABLE)
        val aviso = Notification.Builder(contexto, CANAL).setSmallIcon(R.drawable.mascote_liso).setContentTitle(titulo).setContentText(texto)
            .setStyle(Notification.BigTextStyle().bigText(texto)).setContentIntent(abre).setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setCategory(Notification.CATEGORY_MESSAGE)
        for ((rotulo, acao) in botoes) {
            val toque = Intent(contexto, AvisaReceiver::class.java).setAction(acao).putExtra("marca", marca)
            // O que ela escreve no aviso entra neste recado, e por isso ele não pode ser fixo.
            val tipo = if (acao == OUTRA && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else if (acao == OUTRA) 0 else PendingIntent.FLAG_IMMUTABLE
            val leva = PendingIntent.getBroadcast(contexto, (acao + marca).hashCode(), toque, PendingIntent.FLAG_UPDATE_CURRENT or tipo)
            val botao = Notification.Action.Builder(Icon.createWithResource(contexto, R.drawable.mascote_liso), rotulo, leva)
            if (acao == OUTRA) botao.addRemoteInput(RemoteInput.Builder(ESCRITO).setLabel("O que devo fazer?").build())
            // Bloqueado, quem pegar o celular não decide por ela.
            if (Build.VERSION.SDK_INT >= 31) botao.setAuthenticationRequired(true)
            aviso.addAction(botao.build())
        }
        avisos(contexto).notify(marca, AVISO, aviso.build())
    }

    private val DE_CODIGO get() = Proposta("mandou um áudio que fala de código ou senha, e esse eu deixo com você")
    const val ESCRITO = "escrito"
    private const val OUVIR = "piko.celular.AVISA_OUVIR"
    private const val FAZER = "piko.celular.AVISA_FAZER"
    private const val ENVIAR = "piko.celular.AVISA_ENVIAR"
    private const val OUTRA = "piko.celular.AVISA_OUTRA"
}

/** Os botões do aviso. Só o próprio Piko e o Android falam com este receptor. */
class AvisaReceiver : BroadcastReceiver() {
    override fun onReceive(contexto: Context, recado: Intent) {
        val escrito = numaLinha(RemoteInput.getResultsFromIntent(recado)?.getCharSequence(Avisa.ESCRITO))
        Avisa.tocou(contexto.applicationContext, recado.action.orEmpty(), recado.getStringExtra("marca").orEmpty(), escrito)
    }
}
