package piko.celular

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.speech.tts.TextToSpeech
import piko.nucleo.App
import piko.nucleo.Chamado
import piko.nucleo.DA_ROTINA
import piko.nucleo.PARA_APRENDER
import piko.nucleo.Regras
import piko.nucleo.VozDoCelular
import piko.nucleo.chamado
import piko.nucleo.comoPedir
import piko.nucleo.gastoEmReais
import piko.nucleo.nomeOuvido
import piko.nucleo.normalizar
import piko.nucleo.quandoFalado
import piko.nucleo.serveDeApelido
import piko.nucleo.vozesParaEscolher
import java.util.Locale
import java.time.LocalDateTime
import kotlin.concurrent.thread

/** Cada assunto da primeira tela. */
enum class Assunto { ROTINAS, AGENDADOS, EXEMPLOS, PENSA, FALAR, BANCO, PERMISSOES, GUARDADO, VERSAO }

/** Um assunto por vez, aberto pela primeira tela. */
class AssuntoActivity : Pagina() {
    private lateinit var config: Config
    private lateinit var qual: Assunto
    private var instalados = emptyList<App>()
    private var procurando = "" // o que dizer da procura de versão nova

    override fun onCreate(guardado: Bundle?) {
        super.onCreate(guardado)
        config = Config(this)
        qual = Assunto.entries.firstOrNull { it.name == intent.getStringExtra("parte") } ?: Assunto.PERMISSOES
        if (guardado == null && intent.getBooleanExtra("escolher", false)) escolherIa()
        if (qual != Assunto.BANCO) return
        thread(name = "aplicativos") {
            val lidos = Nomes(this).todos().distinctBy { it.pacote }.sortedBy { normalizar(it.nome) }
            runOnUiThread {
                instalados = lidos
                if (!isDestroyed) refazer()
            }
        }
    }

    override fun montar() = when (qual) {
        Assunto.ROTINAS -> ensinadas()
        Assunto.AGENDADOS -> agendadas()
        Assunto.EXEMPLOS -> comoUsar()
        Assunto.PENSA -> quemPensa()
        Assunto.FALAR -> falar()
        Assunto.BANCO -> comOBanco()
        Assunto.PERMISSOES -> permissoes()
        Assunto.GUARDADO -> guardadas()
        Assunto.VERSAO -> versao()
    }

    // --- voz e boneco ---

    private fun falar() {
        cabeca("Voz e boneco")
        quadro {
            addView(
                chave("Boneco na tela", config.boneco) { sim ->
                    config.boneco = sim
                    PikoServico.vivo?.atendimento?.mostrarBoneco()
                    refazer()
                },
            )
            addView(texto(if (config.boneco) "Toque nele para falar comigo." else "Só aparece enquanto eu trabalho.", 15f, cor = Painel.CLARO))
        }
        quadro {
            addView(chave("Responder falando", config.fala) { sim -> config.fala = sim; refazer() })
            addView(texto(if (config.fala) "Falo e escrevo." else "Respondo só por escrito.", 15f, cor = Painel.CLARO))
        }
        if (config.fala) escolherVoz()
        chamarPeloNome()
    }

    private var prova: TextToSpeech? = null // só para a pessoa ouvir antes de escolher
    private var vozes: List<Pair<VozDoCelular, String>>? = null

    private fun escolherVoz() {
        if (prova == null) prova = TextToSpeech(applicationContext) { _ -> principal.post(::listarVozes) }
        val lista = vozes
        val atual = lista?.firstOrNull { it.first.nome == config.voz }?.second ?: "padrão do celular"
        dobra("Voz do Piko", if (lista == null) "procurando…" else atual) {
            if (lista?.isEmpty() == true) addView(texto("Não achei voz brasileira neste celular. Instale uma nas vozes do Android.", 16f, cor = Painel.CLARO))
            if (!lista.isNullOrEmpty()) addView(texto("Toque para ouvir e escolher.", 16f, cor = Painel.CLARO))
            (lista.orEmpty().map { it.first.nome to it.second } + ("" to "Padrão do celular")).forEach { (nome, rotulo) ->
                addView(pilula(if (nome == config.voz) "$rotulo  ✓" else rotulo, forte = nome == config.voz).apply { setOnClickListener { escolher(nome) } }, embaixo(8))
            }
            if (lista.orEmpty().any { it.first.internet }) mais(
                "As vozes pela internet podem soar melhor, mas o que eu falo passa pelo serviço de voz do celular, e isso inclui as mensagens que " +
                    "eu conto. Sem sinal, uso a padrão.",
            )
            addView(pilula("Vozes do Android", forte = false).apply { setOnClickListener { vozesDoAndroid() } }, embaixo(16))
        }
    }

    private fun listarVozes() {
        val prova = prova ?: return
        vozes = vozesParaEscolher(prova.vozes().map { it.comoEscolha() })
        PikoServico.vivo?.atendimento?.trocarVoz()
        refazer()
    }

    /** Lá ela pode instalar outra voz ou trocar o motor: na volta, pergunto tudo de novo. */
    private fun vozesDoAndroid() {
        prova?.shutdown()
        prova = null
        vozes = null
        abrir(Intent("com.android.settings.TTS_SETTINGS"))
    }

    private fun escolher(nome: String) {
        config.voz = nome
        prova?.run {
            language = Locale.forLanguageTag("pt-BR") // volta à padrão
            vozes().firstOrNull { it.name == nome }?.let { voice = it }
            speak("Oi, eu sou o Piko. Chegou uma mensagem para você. Quer responder?", TextToSpeech.QUEUE_FLUSH, null, "prova")
        }
        refazer()
    }

    override fun onDestroy() {
        prova?.shutdown()
        prova = null
        super.onDestroy()
    }

    private fun chamarPeloNome() = quadro {
        if (Build.VERSION.SDK_INT < Escuta.ANDROID) {
            addView(texto("Chamar pelo nome", 17f))
            addView(texto("Precisa do Android 13 ou mais novo.", 15f, cor = Painel.CLARO))
            return@quadro
        }
        addView(
            chave("Chamar pelo nome", config.peloNome) { sim ->
                config.peloNome = sim
                if (sim && !tem(Manifest.permission.RECORD_AUDIO)) pedir(Manifest.permission.RECORD_AUDIO)
                PikoServico.vivo?.atendimento?.cuidarDaEscuta()
                refazer()
            },
        )
        addView(texto("Diga “Piko, abre o WhatsApp”, sem tocar em nada.", 15f, cor = Painel.CLARO))
        if (config.peloNome) {
            val escuta = PikoServico.vivo?.atendimento?.escuta
            val explica = listOf(
                if (config.apelidos.isEmpty()) "" else "Também atendo quando ouço ${config.apelidos.joinToString(" ou ") { "“$it”" }}.",
                escuta?.ultima?.takeIf { it.isNotEmpty() }?.let { "A última fala que ouvi começava com “$it”." }.orEmpty(),
                escuta?.problema.orEmpty(),
            ).filter { it.isNotEmpty() }.joinToString(" ")
            if (explica.isNotEmpty()) addView(texto(explica, 15f, cor = Painel.CLARO), embaixo(6))
            addView(pilula("Ensinar a minha voz", forte = false).apply { setOnClickListener { ensinarVoz() } }, embaixo(12))
            if (config.apelidos.isNotEmpty()) {
                addView(pilula("Esquecer os nomes que aprendi", forte = false).apply { setOnClickListener { config.apelidos = emptySet(); refazer() } }, embaixo(8))
            }
        }
        mais(
            "Só com a tela acesa, e gasta mais bateria. O microfone fica aberto esperando o meu nome. Para eu saber se é comigo, o começo do que for dito " +
                "perto do celular passa pelo reconhecimento de fala do Google, que pode usar a internet.",
        )
    }

    /** O reconhecimento escreve “Piko” de um jeito para cada voz. A pessoa diz três frases, e eu guardo como o meu nome chega na dela. */
    private fun ensinarVoz() {
        val escuta = PikoServico.vivo?.atendimento?.escuta?.takeIf { tem(Manifest.permission.RECORD_AUDIO) }
        if (escuta == null) {
            AlertDialog.Builder(this).setMessage("Antes, ligue “Ver e tocar na tela” e permita o microfone.").setPositiveButton("Fechar", null).show()
            return
        }
        val nomes = mutableListOf<String>()
        fun frase(n: Int) = "${n + 1} de ${PARA_APRENDER.size}. Diga como você falaria comigo:\n\n“${PARA_APRENDER[n]}”"
        val aviso = AlertDialog.Builder(this).setTitle("Ensinar a minha voz").setMessage(frase(0)).setPositiveButton("Fechar", null).show()
        aviso.setOnDismissListener {
            escuta.aprendiz = null
            refazer()
        }
        escuta.aprendiz = { textos ->
            val nome = nomeOuvido(textos, PARA_APRENDER[nomes.size])
            if (nome != null) nomes += nome
            aviso.setMessage(
                when {
                    nome == null -> "Não ouvi o começo. Chegue mais perto e diga tudo de uma vez.\n\n${frase(nomes.size)}"
                    nomes.size < PARA_APRENDER.size -> "Ouvi “$nome”.\n\n${frase(nomes.size)}"
                    else -> aprendi(nomes).also { escuta.aprendiz = null }
                },
            )
        }
    }

    /** Guarda os nomes que eu ainda não atendia e conta à pessoa como ficou. */
    private fun aprendi(nomes: List<String>): String {
        val novos = nomes.filter { chamado(it, acabou = true) !is Chamado.Comigo }.toSet()
        val (servem, comuns) = novos.partition(::serveDeApelido)
        config.apelidos += servem
        val fica = if (servem.isEmpty()) "Pronto. A sua voz chega bem." else "Pronto. Agora também atendo quando ouvir ${servem.joinToString(" ou ") { "“$it”" }}."
        if (comuns.isEmpty()) return fica
        val chega = "Às vezes o meu nome chega como ${comuns.joinToString(" ou ") { "“$it”" }}, que é palavra de todo dia, e aí posso não atender. Diga o P com mais força, ou “Ei, Piko”."
        return if (servem.isEmpty()) chega else "$fica\n\n$chega"
    }

    // --- as permissões ---

    private fun permissoes() {
        cabeca("Permissões", "Toque no que falta.")
        val vivo = PikoServico.vivo
        fun LinearLayout.uma(nome: String, para: String, dada: Boolean, falta: String = "permitir", faz: () -> Unit) =
            linha(nome, if (dada) "✓" else falta, if (dada) Tom.LIGADO else Tom.FALTA, para, faz = faz.takeIf { !dada })
        grupo("Para funcionar") {
            uma("Ver e tocar na tela", "É o que deixa eu usar os aplicativos.", vivo != null, "ligar") {
                if (PikoServico.permitido(context) && !Volta.liberada(context)) paradoPeloCelular() else explicarAcessibilidade()
            }
            uma("Microfone", "Para ouvir você.", tem(Manifest.permission.RECORD_AUDIO)) { pedir(Manifest.permission.RECORD_AUDIO) }
            if (Build.VERSION.SDK_INT >= 33) uma("Avisos", "Para mostrar os meus avisos.", tem(Manifest.permission.POST_NOTIFICATIONS)) { pedir(Manifest.permission.POST_NOTIFICATIONS) }
        }
        grupo("Se quiser") {
            uma("Ler notificações", "Para contar e responder mensagens.", OuvinteServico.permitido(context)) { abrir(notificacoes()) }
            uma("Contatos", "Para achar “a Maria” pelo nome.", tem(Manifest.permission.READ_CONTACTS)) { pedir(Manifest.permission.READ_CONTACTS) }
            uma("Arquivos", "Para achar e enviar fotos e documentos, e ouvir áudios do WhatsApp.", Environment.isExternalStorageManager()) {
                abrir(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            }
            uma("Lugares", "Para começar algo quando você chega ou sai.", Lugares.permitido(context)) {
                pedir(if (tem(Manifest.permission.ACCESS_FINE_LOCATION)) Manifest.permission.ACCESS_BACKGROUND_LOCATION else Manifest.permission.ACCESS_FINE_LOCATION)
            }
            uma("Botões de volume", "Segure os dois por 3 segundos para me ligar.", PikoServico.volumeLiga(context), "escolher") { explicarVolume() }
        }
        partidaAutomatica()?.let { tela ->
            dobra("O celular me desliga sozinho?") {
                addView(texto("1. Na lista, ligue o Piko.\n2. Na página do Piko, em economia de bateria, escolha “Sem restrições”.", 16f, cor = Painel.CLARO))
                addView(pilula("Abrir a lista", forte = false).apply { setOnClickListener { abrir(tela) } }, embaixo(12))
                addView(pilula("Abrir a página do Piko", forte = false).apply { setOnClickListener { abrir(paginaDoAplicativo()) } }, embaixo(8))
            }
        }
        if (vivo == null && !Volta.liberada(this)) ajudaDaAcessibilidade()
        quadro {
            mais(
                "Contatos: o número não vai para a IA.\n\nArquivos: nunca apago sem o seu dedo.\n\nNotificações: só leio quando você pede, ou deixa ligado " +
                    "o atendente ou os avisos de mensagem. Banco e código ficam de fora.\n\nLugares: escolha “Permitir o tempo todo”. O lugar fica no celular.",
            )
        }
    }

    private fun paradoPeloCelular() {
        AlertDialog.Builder(this).setTitle("O celular me parou").setMessage("A chave ficou ligada. Na tela que vai abrir, desligue o Piko e ligue de novo.")
            .setPositiveButton("Abrir") { _, _ -> abrirAcessibilidade() }.setNegativeButton("Agora não", null).show()
    }

    private fun explicarVolume() {
        AlertDialog.Builder(this).setTitle("Botões de volume")
            .setMessage("Na próxima tela, toque em Piko e ligue o “Atalho do Piko”. Se ele perguntar qual, escolha os botões de volume.")
            .setPositiveButton("Abrir") { _, _ -> abrirAcessibilidade() }.setNegativeButton("Agora não", null).show()
    }

    /** O Android só deixa pedir “o tempo todo” depois do “enquanto usa”. */
    override fun permitiram(permissao: String) {
        if (permissao == Manifest.permission.ACCESS_FINE_LOCATION) pedir(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        if (permissao == Manifest.permission.ACCESS_BACKGROUND_LOCATION) Lugares.marcar(this)
    }

    private fun explicarAcessibilidade() {
        val liberada = Volta.liberada(this)
        val ajuda = if (liberada) "" else "\n\nNa próxima tela, toque em Piko (pode estar em “Apps baixados” ou “Apps instalados”) e ligue a chave."
        AlertDialog.Builder(this).setTitle("Antes de ligar").setMessage(getString(R.string.servico) + ajuda)
            .setPositiveButton(if (liberada) "Concordo, ligar" else "Concordo, abrir") { _, _ -> if (liberada) Volta.ligar(this) else abrirAcessibilidade() }
            .setNegativeButton("Agora não", null).show()
    }

    /** A lista da Xiaomi de quem pode ficar ligado. Nos outros celulares ela não existe. */
    private fun partidaAutomatica() = Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT).setPackage("com.miui.securitycenter")
        .takeIf { packageManager.resolveActivity(it, 0) != null }

    // --- o banco ---

    private fun liberar() {
        config.semLiberacao = false
        abrir(PrepararActivity::class.java)
    }

    private fun comOBanco() {
        cabeca("Com o seu banco", "Quando você abre um destes, eu me desligo antes.")
        val desligo = config.desligo
        quadro {
            instalados.filter { it.pacote in desligo || Regras.saio(it, desligo) }.forEach { app -> addView(chave(app.nome, Regras.saio(app, desligo)) { sim -> escolher(app, sim) }) }
            addView(pilula("Pôr outro aplicativo", forte = false).apply { setOnClickListener { outroAplicativo() } }, embaixo(8))
            mais(
                "Muitos bancos não abrem comigo ligado. Para um Pix, peça assim mesmo: eu preparo com a chave e o valor, me desligo e abro o banco. Se ele não " +
                    "aceitar o Pix pronto, o código já está copiado, e é só colar.",
            )
        }
        val sozinha = Volta.sozinha(this)
        if (sozinha) etapa("Voltar sozinho", "Me ligo de novo quando você sai do banco.", false, pronta = true)
        else etapa("Voltar sozinho", "Falta uma liberação, uma vez só, sem cabo e sem computador.", true, "Liberar" to ::liberar)
        if (sozinha && (ajuste(Settings.Global.ADB_ENABLED) || ajuste("adb_wifi_enabled"))) {
            etapa("Desligue a depuração", "Já não serve para nada, e há banco que não abre com ela.", true, "Desligar" to { Volta.desligarDepuracao(this); refazer() })
        }
    }

    private fun escolher(app: App, sim: Boolean) {
        config.desligo += app.pacote to sim
        PikoServico.vivo?.atendimento?.lerIcones()
    }

    private fun outroAplicativo() {
        AlertDialog.Builder(this).setTitle("Ao abrir qual eu me desligo?").setItems(instalados.map { it.nome }.toTypedArray()) { _, n ->
            escolher(instalados[n], true)
            refazer()
        }.show()
    }

    // --- quem pensa ---

    private fun quemPensa() {
        val plano = config.ia == Config.PLANO
        cabeca("Quem pensa")
        if (plano || config.temIa) etapa("Usando ${nomeDaIa(config)}", IAS.getValue(config.ia).resumo.replaceFirstChar { it.uppercase() } + ".", false, "Trocar" to ::escolherIa, pronta = config.temIa)
        else etapa("Ninguém ainda", "Escolha quem vai pensar por mim.", true, "Escolher" to ::escolherIa)
        if (plano) grupo("O Claude da sua conta") {
            linha("Conector do Claude", if (config.claudeVeio) "ligado" else "falta ligar", if (config.claudeVeio) Tom.LIGADO else Tom.FALTA) { abrir(ConectorActivity::class.java) }
            if (config.claudeVeio) {
                val pronta = config.tarefa.pronta
                linha("Me chamar sozinho", if (pronta) "ligado" else "falta ligar", if (pronta) Tom.LIGADO else Tom.FALTA, "Para falar comigo e receber sugestões.") { abrir(TarefaActivity::class.java) }
            }
        }
        val gasto = config.gastoDeHoje
        if (gasto > 0) lista.addView(texto("Hoje foi ${gastoEmReais(gasto, config.dolar)}, pelo preço cheio da IA e sem impostos.", 15f, cor = Painel.CLARO), embaixo(14))
    }

    private fun escolherIa() {
        AlertDialog.Builder(this).setTitle("Quem vai pensar por ele?")
            .setItems(IAS.values.map { "${it.nome}, ${it.resumo}" }.toTypedArray()) { _, n -> pedirChave(IAS.keys.elementAt(n)) }.show()
    }

    private fun abrirConector() = abrir(Intent(this, ConectorActivity::class.java))

    private fun escolheu(qual: String) {
        config.ia = qual
        PikoServico.vivo?.atendimento?.trocarCerebro()
        refazer()
    }

    private fun pedirChave(qual: String) {
        if (qual == Config.PLANO) {
            escolheu(qual)
            return abrirConector()
        }
        val ia = IAS.getValue(qual)
        val campo = EditText(this).apply {
            hint = "Cole a chave aqui"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val dentro = LinearLayout(this).apply {
            setPadding(dp(24), dp(8), dp(24), 0)
            addView(campo, LinearLayout.LayoutParams(-1, -2))
        }
        AlertDialog.Builder(this).setTitle("Sua chave: ${ia.nome}").setMessage(ia.aviso).setView(dentro)
            .setPositiveButton("Guardar") { _, _ ->
                if (campo.text.isNotBlank()) config.guardarChave(qual, campo.text.toString())
                if (config.chave(qual).isNotEmpty()) escolheu(qual)
            }
            .setNeutralButton("Criar uma chave") { _, _ -> abrir(Intent(Intent.ACTION_VIEW, Uri.parse(ia.pagina))) }
            .setNegativeButton("Cancelar", null).show()
    }

    // --- a versão ---

    private fun versao() {
        cabeca("Versão ${BuildConfig.VERSION_NAME}")
        val pronta = Atualiza.baixada(this)
        val trocar = {
            config.atualizar = !config.atualizar
            Atualiza.marcar(this)
            refazer()
        }
        val procurar = {
            procurando = "Procurando…"
            refazer()
            thread(name = "versao") {
                val achado = Atualiza.procurar(applicationContext)
                runOnUiThread { procurando = achado; if (!isDestroyed) refazer() }
            }
            Unit
        }
        val explica = when {
            pronta.isNotEmpty() -> "A versão $pronta está baixada e conferida."
            procurando.isNotEmpty() -> procurando
            config.atualizar -> "Uma vez por dia, no Wi-Fi, instalo a nova quando você não está usando."
            else -> "Não procuro versão nova sozinho."
        }
        etapa(
            if (config.atualizar) "Atualizar sozinho: ligado" else "Atualizar sozinho: desligado", explica, false,
            if (pronta.isNotEmpty()) "Instalar agora" to { thread(name = "instalar") { Atualiza.instalar(applicationContext) }; Unit } else "Procurar agora" to procurar,
            (if (config.atualizar) "Desligar" else "Ligar") to trocar,
        )
    }

    // --- o que ele guardou ---

    private fun agendadas() {
        val marcados = config.agendados.sortedBy { it.quando }
        cabeca("Agendados")
        config.gatilhos.forEach { g ->
            etapa(
                g.condicao(), (if (g.avisa) "Avisar: " else "Fazer: ") + g.faz, false,
                "Cancelar" to {
                    config.gatilhos = config.gatilhos.filter { it.id != g.id }
                    Lugares.marcar(this)
                    refazer()
                },
            )
        }
        if (marcados.isEmpty() && config.gatilhos.isEmpty()) {
            return etapa("Nada marcado", "Peça “amanhã às 8 manda essa mensagem para a Maria”. Você aprova ao agendar, e eu envio na hora. Pix não se agenda.", false)
        }
        marcados.forEach { qual ->
            etapa(
                quandoFalado(qual.quando, LocalDateTime.now()), qual.resumo(), false,
                "Cancelar" to {
                    Agenda.tirar(this, qual)
                    Agenda.marcar(this)
                    refazer()
                },
            )
        }
    }

    private fun ensinadas() {
        cabeca("Rotinas que você ensinou")
        val rotinas = config.rotinas
        if (rotinas.isEmpty()) return etapa("Nada ainda", "Diga “vou te ensinar a mandar o bom dia” e fale um passo por vez. Depois, é só pedir pelo nome. Ou peça ao Claude para escrever uma: ela chega aqui, e você aprova.", false)
        rotinas.asReversed().forEach { rotina ->
            dobra(rotina.nome.replaceFirstChar { it.uppercase() }, if (rotina.passos.size == 1) "1 passo" else "${rotina.passos.size} passos") {
                addView(texto(rotina.passos.withIndex().joinToString("\n") { (n, passo) -> "${n + 1}. ${passo.dito}" }, 16f, cor = Painel.CLARO))
                if (rotina.antes.isNotEmpty()) addView(
                    pilula("Voltar como era", forte = false).apply {
                        setOnClickListener { config.rotinas = config.rotinas.map { if (it.nome == rotina.nome) it.comoEra() else it }; refazer() }
                    },
                    embaixo(12),
                )
                addView(pilula("Esquecer", forte = false).apply { setOnClickListener { config.rotinas = config.rotinas.filter { it.nome != rotina.nome }; refazer() } }, embaixo(12))
            }
        }
    }

    /** O mesmo “sempre” dos cartões, dado antes: assim nem a primeira vez para no meio. */
    private fun liberarAntes() {
        val apps = Nomes(this).todos().filter(Regras::liberavel).distinctBy { it.pacote }.sortedBy { it.nome.lowercase() }
        if (apps.isEmpty()) return
        val livres = apps.count { it.pacote in config.liberados }
        dobra("Liberar aplicativos", if (livres == 0) "nenhum" else "$livres de ${apps.size}", if (livres == 0) Tom.NEUTRO else Tom.LIGADO) {
            addView(texto("O que você ligar aqui, eu uso sem perguntar.", 16f, cor = Painel.CLARO))
            apps.forEach { app ->
                addView(
                    chave(app.nome, app.pacote in config.liberados) { sim ->
                        if (sim) config.liberados += app.pacote else { config.liberados -= app.pacote; config.diretos -= app.pacote }
                        refazer()
                    },
                    embaixo(4),
                )
                if (Regras.conversa(app.pacote) && app.pacote in config.liberados) addView(
                    chave("Enviar mensagens no ${app.nome} sem perguntar", app.pacote in config.diretos) { sim ->
                        if (sim) config.diretos += app.pacote else config.diretos -= app.pacote
                        refazer()
                    }.apply { setPadding(dp(18), 0, 0, 0) },
                    embaixo(4),
                )
            }
            mais(
                "Antes de cada mensagem, mostro por três segundos para quem vai e o que diz, com o botão de cancelar. Link do Google Maps pode ir. " +
                    "Dinheiro, código, outros links e banco continuam perguntando.",
            )
        }
    }

    private fun guardadas() {
        val notas = config.notas
        val liberados = config.liberados
        val diretos = config.diretos intersect liberados
        val botoes = config.botoes
        cabeca("O que guardei", "O que você me mandou lembrar, e o que faço sem perguntar.")
        liberarAntes()
        if (notas.isEmpty() && liberados.isEmpty() && botoes.isEmpty()) return etapa("Nada ainda", "O que você marcar como “sempre” aparece aqui.", false)
        notas.forEach { nota ->
            quadro {
                addView(texto(nota, 17f))
                addView(pilula("Esquecer", forte = false).apply { setOnClickListener { config.notas -= nota; refazer() } }, embaixo(12))
            }
        }
        botoes.sorted().forEach { botao ->
            val (pacote, lugar, nome) = botao.split("\n")
            etapa(
                if (nome.startsWith(DA_ROTINA)) "Faz sem perguntar: ${nome.removePrefix(DA_ROTINA).replaceFirstChar(Char::uppercase)}" else "Toca sem perguntar: ${nome.replaceFirstChar(Char::uppercase)}",
                "${Nomes(this).de(pacote)}, em ${lugar.take(60)}. Conto três segundos com o que foi preenchido na tela, e o botão de cancelar.",
                false, "Voltar a perguntar isto" to { config.botoes -= botao; refazer() },
            )
        }
        if (liberados.isEmpty()) return
        quadro {
            addView(texto("Aplicativos que ele usa sem perguntar", 17f, forte = true))
            addView(texto(liberados.joinToString("\n", transform = Nomes(context)::de), 16f, cor = Painel.CLARO).apply { setPadding(0, dp(4), 0, 0) })
            addView(
                pilula("Voltar a perguntar", forte = false).apply {
                    setOnClickListener {
                        config.liberados = emptySet()
                        config.diretos = emptySet()
                        refazer()
                    }
                },
                embaixo(12),
            )
        }
        if (diretos.isEmpty()) return
        etapa(
            "Mensagens que vão sem perguntar",
            "${diretos.joinToString(", ", transform = Nomes(this)::de)}. Antes de cada uma, mostro por três segundos para quem vai e o que diz, com o botão " +
                "de cancelar. Se ela fala de dinheiro, leva código ou link que não é do Google Maps, ou vai para um banco, eu pergunto.",
            false, "Perguntar antes de enviar" to { config.diretos = emptySet(); refazer() },
        )
    }

    private fun comoUsar() {
        cabeca("Exemplos do que pedir")
        quadro {
            addView(texto(EXEMPLOS, 17f).apply { setLineSpacing(dp(6).toFloat(), 1f) })
            val peloNome = config.peloNome && Build.VERSION.SDK_INT >= Escuta.ANDROID
            addView(texto(comoPedir(config.boneco, config.ia == Config.PLANO, peloNome), 16f, cor = Painel.CLARO), embaixo(12))
        }
    }

    companion object {
        fun nomeDaIa(config: Config) = IAS.getValue(config.ia).nome

        private class Ia(val nome: String, val resumo: String, val pagina: String, val aviso: String)

        private val IAS = linkedMapOf(
            Config.PLANO to Ia("Claude com o seu plano", "sem chave e sem cobrança à parte", "", ""),
            "gemini" to Ia(
                "Gemini", "do Google", "https://aistudio.google.com/apikey",
                "A chave é de graça no Google AI Studio, com limite por dia. No plano grátis, o Google pode usar e ler o que passa por ela, " +
                    "e isso inclui o texto das telas que o Piko lê. Para usar com o banco, prefira o plano pago.",
            ),
            "claude" to Ia(
                "Claude com chave", "da Anthropic", "https://platform.claude.com/settings/keys",
                "A chave é do site platform.claude.com e cobra por uso.",
            ),
        )
        private const val EXEMPLOS = "“Manda um Pix de 50 reais pra Maria”\n“Avisa o João no WhatsApp que eu chego às 8”\n“Tira uma selfie e manda pra Ana”\n" +
            "“Apaga o boleto de maio dos downloads”\n“Liga a lanterna”"
    }
}
