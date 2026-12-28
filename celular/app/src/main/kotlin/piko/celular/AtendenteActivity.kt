package piko.celular

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import piko.nucleo.App
import piko.nucleo.Notificacao
import piko.nucleo.PedidoDoCliente
import piko.nucleo.Recado
import piko.nucleo.Regras
import piko.nucleo.Vigia
import piko.nucleo.erroDoRecado
import piko.nucleo.naoSeAgenda
import piko.nucleo.quandoFalado
import piko.nucleo.recadoPara
import java.time.LocalDateTime
import kotlin.concurrent.thread

/** O que o atendente sabe, onde responde e quando pode ir sozinho. Só o dedo da pessoa muda isto. */
class AtendenteActivity : Pagina() {
    private lateinit var config: Config
    private var teste = ""

    override fun montar() {
        config = Config(this)
        when (intent.getStringExtra("parte")) {
            CONTAR -> {
                cabeca("Me contar o que chega", "Digo quem escreveu, o que quer, e ofereço o próximo passo.")
                falta(pensa = config.vigia.ligado)
                vigia()
            }
            RECADO -> {
                cabeca("Recado de ausência", "Quem escrever no WhatsApp recebe uma vez, até a hora que você disser.")
                falta(pensa = false)
                recado()
            }
            else -> atender()
        }
    }

    private fun atender() {
        val e = config.escopo
        cabeca("Atendente", "Preparo a resposta dos clientes que você escolher.")
        falta(pensa = true)
        val pode = e.texto.isNotBlank() && e.apps.isNotEmpty()
        val estado = when {
            e.pronto && !e.escolheu -> "Estou atendendo todo mundo. Para deixar de fora os contatos pessoais, diga abaixo quem atender."
            e.pronto -> "Estou atendendo só quem você escolheu." + if (e.sozinho) " Respondo sozinho, no horário." else " Eu sugiro, e você toca em Enviar."
            e.ligado || pode -> "Está desligado."
            else -> "Antes, escreva o que posso responder e escolha os aplicativos."
        }
        val ligar = (if (e.ligado) "Desligar" else "Ligar o atendente") to { mudar(config.escopo.copy(ligado = !e.ligado)) }
        if (e.ligado || pode) etapa("Atender mensagens", estado, !e.ligado, ligar, pronta = e.pronto) else etapa("Atender mensagens", estado, false)
        dobra("O que posso responder", if (e.texto.isBlank()) "falta" else "escrito", if (e.texto.isBlank()) Tom.FALTA else Tom.NEUTRO) {
            addView(texto("Escreva como a um colega novo: o que dizer, e o que deixar para você.", 16f, cor = Painel.CLARO))
            val campo = campo(e.texto, "Entregamos de segunda a sábado, das 8 às 17.\nPedido mínimo: 10 unidades.\nDesconto e reclamação: deixar comigo.", 6)
            addView(campo, embaixo(10))
            addView(pilula("Guardar", forte = true).apply { setOnClickListener { mudar(config.escopo.copy(texto = campo.text.toString().trim())) } }, embaixo(10))
        }
        dobra("Onde", if (e.apps.isEmpty()) "falta" else e.apps.joinToString(", ", transform = Nomes(this)::de), if (e.apps.isEmpty()) Tom.FALTA else Tom.NEUTRO) {
            val conversas = Nomes(context).todos().filter { Regras.conversa(it.pacote) }.distinctBy { it.pacote }
            if (conversas.isEmpty()) addView(texto("Não achei WhatsApp nem Instagram neste celular.", 16f, cor = Painel.CLARO))
            conversas.forEach { app ->
                addView(chave(app.nome, app.pacote in e.apps) { sim -> mudar(config.escopo.let { it.copy(apps = if (sim) it.apps + app.pacote else it.apps - app.pacote) }) }, embaixo(6))
            }
        }
        quem()
        sozinho()
        pedido()
        if (e.texto.isNotBlank()) testar()
        quadro {
            mais(
                "O jeito fácil é contar ao Claude: “prepara o atendente do Piko”. Ele organiza e manda para cá, e só vale com o seu toque.\n\nA mensagem do cliente e o " +
                    "seu texto vão para a sua conta do Claude ou para a IA da sua chave. De quem não está na sua escolha, não vai nada. No plano grátis do Gemini, " +
                    "o Google pode usar o que recebe para melhorar os produtos dele. Grupos, bancos e códigos ficam de fora.",
            )
        }
    }

    /** Contar o que chega e oferecer o próximo passo. */
    private fun vigia() {
        if (!OuvinteServico.permitido(this)) return
        val conversas = Nomes(this).todos().filter { Regras.conversa(it.pacote) }.map { it.pacote }.toSet()
        val v = config.vigia
        fun muda(novo: Vigia) {
            config.vigia = novo
            refazer()
        }
        quadro {
            addView(chave("Me contar", v.ligado) { sim -> muda(config.vigia.copy(ligado = sim, apps = conversas)) }, embaixo(6))
            if (!v.ligado) return@quadro mais(CONTAR_MAIS)
            addView(chave("Falar em voz alta", v.falar) { sim -> muda(config.vigia.copy(falar = sim)) }, embaixo(6))
            if (!Audios.podeLer()) {
                addView(texto("Para eu contar os áudios do WhatsApp sem abrir a conversa, permita os arquivos.", 16f, cor = Painel.CLARO), embaixo(8))
                addView(pilula("Permitir arquivos", forte = true).apply { setOnClickListener { abrir(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))) } }, embaixo(8))
            }
            addView(chave("Se precisar, abrir a conversa para transcrever", v.ouvir) { sim -> muda(config.vigia.copy(ouvir = sim)) }, embaixo(6))
            if (v.ouvir) addView(texto("Só quando não acho o arquivo do áudio. Abro por uns segundos, e quem mandou vê que foi lido.", 16f, cor = Painel.CLARO), embaixo(4))
            addView(chave("De qualquer pessoa", v.todos) { sim -> muda(config.vigia.copy(todos = sim)) }, embaixo(6))
            if (v.todos) {
                addView(texto("Cada mensagem vai para a IA e gasta um pouco do seu limite.", 16f, cor = Painel.CLARO), embaixo(4))
            } else {
                addView(texto("Quem tem esta palavra no nome da agenda", 16f, cor = Painel.CLARO), embaixo(8))
                val palavra = campo(v.palavra, "O nome da empresa, por exemplo", 1)
                addView(palavra, embaixo(4))
                addView(texto("E estas pessoas, um nome por linha, igual ao da notificação", 16f, cor = Painel.CLARO), embaixo(8))
                val nomes = campo(v.contatos.joinToString("\n"), "Mãe", 3)
                addView(nomes, embaixo(4))
                val guardar = pilula("Guardar de quem", forte = false)
                guardar.setOnClickListener {
                    val lista = nomes.text.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                    muda(config.vigia.copy(palavra = palavra.text.toString().trim(), contatos = lista))
                }
                addView(guardar, embaixo(10))
            }
            val quantos = config.costumes.size
            mais(CONTAR_MAIS)
            if (quantos == 0) return@quadro
            addView(texto("Aprendi com as suas últimas $quantos escolhas.", 16f, cor = Painel.CLARO), embaixo(10))
            addView(pilula("Esquecer o que aprendi", forte = false).apply { setOnClickListener { config.costumes = emptyList(); refazer() } }, embaixo(8))
        }
    }

    /** O recado de quem está ocupado: o mesmo para todos, uma vez para cada um, e com hora para acabar. */
    private fun recado() {
        val r = config.recado
        val agora = LocalDateTime.now()
        if (r.vale(agora)) {
            val texto = "“${recadoPara(r.texto, "Ana")}”\n\nVai uma vez para cada um que escrever, e se desliga ${quandoFalado(r.ate!!, agora)}. Já foi para ${r.quantos}. " +
                "O atendente espera até lá."
            return etapa("Recado ligado", texto, false, "Desligar o recado" to { config.recado = Recado(); refazer() }, pronta = true)
        }
        val conversas = Nomes(this).todos().filter { Regras.conversa(it.pacote) && "whatsapp" in it.pacote }.distinctBy { it.pacote }
        if (conversas.isEmpty() || !OuvinteServico.permitido(this)) return
        quadro {
            addView(texto("{nome} vira o primeiro nome do contato. Grupos não recebem.", 16f, cor = Painel.CLARO))
            val campo = campo(r.texto.ifEmpty { "Oi, {nome}! Agora não consigo falar, mas te respondo assim que puder." }, "", 3)
            addView(campo, embaixo(10))
            addView(texto("Até as… (hora de 0 a 23)", 16f, cor = Painel.CLARO), embaixo(8))
            val ate = campo("", "19", 1).apply { inputType = InputType.TYPE_CLASS_NUMBER }
            addView(ate, embaixo(4))
            addView(
                pilula("Ligar o recado", forte = false).apply {
                    setOnClickListener {
                        val dito = piko.nucleo.numaLinha(campo.text)
                        val hora = ate.text.toString().toIntOrNull()?.takeIf { it in 0..23 }
                        val erro = erroDoRecado(dito) ?: if (hora == null) "diga até que hora, de 0 a 23" else null
                        if (erro != null) return@setOnClickListener Toast.makeText(context, erro.replaceFirstChar { it.uppercase() }, Toast.LENGTH_LONG).show()
                        val ja = LocalDateTime.now()
                        val fim = ja.toLocalDate().atTime(hora!!, 0).let { if (it.isAfter(ja)) it else it.plusDays(1) }
                        config.recado = Recado(dito, conversas.map { it.pacote }.toSet(), fim, desde = System.currentTimeMillis())
                        refazer()
                    }
                },
                embaixo(10),
            )
        }
    }

    private fun falta(pensa: Boolean) {
        if (pensa && config.tarefa.pronta && Atende.ia(config) != null) quadro {
            addView(texto("Quem pensa", 18f, forte = true))
            addView(chave("O Claude da minha conta", config.atendePeloPlano) { sim -> config.atendePeloPlano = sim; refazer() }, embaixo(6))
            addView(texto("Desligado, uso a sua chave: responde mais rápido, e é cobrado à parte.", 16f, cor = Painel.CLARO), embaixo(4))
        }
        val faltas = listOfNotNull(
            Triple("Falta ler as notificações", "É por elas que a mensagem chega a mim.", "Permitir" to { abrir(notificacoes()) }).takeIf { !OuvinteServico.permitido(this) },
            Triple("Falta poder avisar", "É no aviso que você vê a mensagem e toca nos botões.", "Permitir" to { pedir(Manifest.permission.POST_NOTIFICATIONS) })
                .takeIf { Build.VERSION.SDK_INT >= 33 && !tem(Manifest.permission.POST_NOTIFICATIONS) },
            Triple(SEM_IA, "Sem isso, eu não sugiro nada. O Claude da sua conta precisa do plano Pro ou maior.", "Usar o Claude" to { abrir(if (config.claudeVeio) TarefaActivity::class.java else ConectorActivity::class.java) })
                .takeIf { pensa && !Atende.pensa(config) },
        )
        val (nome, explica, botao) = faltas.firstOrNull() ?: return
        etapa(nome, explica + if (faltas.size > 1) " Depois, falta mais ${faltas.size - 1}." else "", true, botao)
        if (nome == SEM_IA) {
            dobra("Ou usar uma chave do Gemini") {
                addView(texto("No plano grátis, o Google pode usar as mensagens para melhorar os produtos dele.", 16f, cor = Painel.CLARO))
                val campo = campo("", "Chave do Gemini", 1)
                campo.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                addView(campo, embaixo(8))
                val guardar = pilula("Guardar a chave", forte = false)
                guardar.setOnClickListener {
                    if (campo.text.isNotBlank()) config.guardarChave("gemini", campo.text.toString())
                    refazer()
                }
                addView(guardar, embaixo(10))
            }
        }
    }

    private fun testar() = dobra("Testar", "sem enviar nada") {
        addView(texto("Escreva como um cliente, e eu mostro o que responderia.", 16f, cor = Painel.CLARO))
        val campo = campo("", "Vocês entregam no sábado?", 2)
        addView(campo, embaixo(10))
        addView(
            pilula("Ver a resposta", forte = false).apply {
                setOnClickListener {
                    val pergunta = campo.text.toString().trim()
                    if (pergunta.isEmpty()) return@setOnClickListener
                    text = "Pensando…"
                    isEnabled = false
                    thread(name = "teste-do-atendente") {
                        val veio = try {
                            val n = Notificacao(App("WhatsApp", "com.whatsapp"), "Cliente", listOf(pergunta), true, "teste")
                            Atende.parecer(this@AtendenteActivity, n).let { if (it.resposta.isEmpty()) "Deixaria com você: ${it.motivo}." else "Responderia: ${it.resposta}" }
                        } catch (erro: RuntimeException) {
                            "Não deu: ${erro.message}."
                        }
                        runOnUiThread { teste = "“$pergunta”\n$veio"; if (!isDestroyed) refazer() }
                    }
                }
            },
            embaixo(10),
        )
        if (teste.isNotEmpty()) addView(texto(teste, 16f), embaixo(10))
    }

    private fun sozinho() {
        val e = config.escopo
        dobra("Responder sozinho", if (!e.sozinho) "não" else if (e.de == e.ate) "o dia todo" else "das ${e.de}h às ${e.ate}h", if (e.sozinho) Tom.LIGADO else Tom.NEUTRO) {
            addView(texto("Espero 10 segundos com o botão de cancelar. Dinheiro, link e código sempre perguntam.", 16f, cor = Painel.CLARO))
            addView(chave("Responder sozinho", e.sozinho) { sim -> mudar(config.escopo.copy(sozinho = sim)) }, embaixo(6))
            addView(texto("Das… até as… (horas de 0 a 23; iguais é o dia todo)", 16f, cor = Painel.CLARO), embaixo(8))
            fun hora(n: Int) = campo("$n", "", 1).apply { inputType = InputType.TYPE_CLASS_NUMBER }
            val de = hora(e.de)
            val ate = hora(e.ate)
            addView(
                LinearLayout(context).apply {
                    addView(de, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(ate, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
                },
                embaixo(4),
            )
            addView(
                pilula("Guardar o horário", forte = false).apply {
                    setOnClickListener {
                        fun lida(c: EditText, senao: Int) = c.text.toString().toIntOrNull()?.takeIf { it in 0..23 } ?: senao
                        mudar(config.escopo.copy(de = lida(de, e.de), ate = lida(ate, e.ate)))
                    }
                },
                embaixo(10),
            )
        }
    }

    private fun quem() {
        val e = config.escopo
        dobra("Quem atender", listOfNotNull(e.palavra.takeIf { it.isNotBlank() }?.let { "“$it”" }, e.contatos.size.takeIf { it > 0 }?.let { "$it na lista" }).joinToString(" e ").ifEmpty { "qualquer um" }) {
            addView(texto("Só estas pessoas. No Instagram, a palavra não vale: ponha os nomes.", 16f, cor = Painel.CLARO))
            addView(texto("Quem tem esta palavra no nome", 16f, cor = Painel.CLARO), embaixo(8))
            val palavra = campo(e.palavra, "O nome da empresa, por exemplo", 1)
            addView(palavra, embaixo(4))
            addView(texto("E estas pessoas, um nome por linha, igual ao da notificação", 16f, cor = Painel.CLARO), embaixo(8))
            val nomes = campo(e.contatos.joinToString("\n"), "Loja de Exemplo", 3)
            addView(nomes, embaixo(4))
            addView(texto("Nunca atender, um nome por linha", 16f, cor = Painel.CLARO), embaixo(8))
            val nunca = campo(e.nunca.joinToString("\n"), "", 2)
            addView(nunca, embaixo(4))
            addView(
                pilula("Guardar quem atender", forte = false).apply {
                    setOnClickListener {
                        fun lista(c: EditText) = c.text.lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                        mudar(config.escopo.copy(palavra = palavra.text.toString().trim(), contatos = lista(nomes), nunca = lista(nunca)))
                    }
                },
                embaixo(10),
            )
        }
    }

    private fun pedido() {
        val e = config.escopo
        dobra("Pedido que começa uma rotina", if (e.pedido.pronto) e.pedido.rotina else "nenhum") {
            addView(texto("O cliente pede, eu pergunto quantos e começo a rotina. Acima do máximo, pergunto a você.", 16f, cor = Painel.CLARO))
            val rotinas = config.rotinas.map { it.nome }
            if (rotinas.isEmpty()) return@dobra addView(texto("Você ainda não ensinou nenhuma rotina.", 16f), embaixo(8))
            addView(texto("O que o cliente pede", 16f, cor = Painel.CLARO), embaixo(8))
            val assunto = campo(e.pedido.assunto, "Caixa emprestada, engradado", 1)
            addView(assunto, embaixo(4))
            addView(texto("A rotina", 16f, cor = Painel.CLARO), embaixo(8))
            var qual = e.pedido.rotina.takeIf { it in rotinas } ?: rotinas.first()
            val escolha = pilula("$qual  ▾", forte = false).apply {
                setOnClickListener {
                    AlertDialog.Builder(context).setTitle("Qual rotina?")
                        .setSingleChoiceItems(rotinas.toTypedArray(), rotinas.indexOf(qual)) { aviso, n ->
                            qual = rotinas[n]
                            text = "$qual  ▾"
                            aviso.dismiss()
                        }.show()
                }
            }
            addView(escolha, embaixo(4))
            addView(texto("O máximo que vai sem perguntar", 16f, cor = Painel.CLARO), embaixo(8))
            val maximo = campo(if (e.pedido.maximo > 0) "${e.pedido.maximo}" else "", "10", 1).apply { inputType = InputType.TYPE_CLASS_NUMBER }
            addView(maximo, embaixo(4))
            addView(texto("O que dizer ao cliente quando terminar ({} vira o número)", 16f, cor = Painel.CLARO), embaixo(8))
            val fim = campo(e.pedido.confirmacao, "Prontinho, suas {} caixas foram liberadas.", 2)
            addView(fim, embaixo(4))
            addView(
                pilula("Guardar o pedido", forte = false).apply {
                    setOnClickListener {
                        val ate = maximo.text.toString().toIntOrNull() ?: 0
                        val falta = if (assunto.text.isBlank()) "o que o cliente pede" else if (ate < 1) "o máximo que vai sem perguntar" else ""
                        if (falta.isNotEmpty()) return@setOnClickListener Toast.makeText(context, "Falta dizer $falta.", Toast.LENGTH_LONG).show()
                        if (config.rotinas.firstOrNull { it.nome == qual }?.let(::naoSeAgenda) == true) {
                            return@setOnClickListener Toast.makeText(context, "“$qual” mexe com dinheiro ou apaga algo, e isso não começa sozinho.", Toast.LENGTH_LONG).show()
                        }
                        mudar(config.escopo.copy(pedido = PedidoDoCliente(assunto.text.toString().trim(), qual, ate, fim.text.toString().trim())))
                    }
                },
                embaixo(10),
            )
        }
    }

    private fun mudar(novo: piko.nucleo.Escopo) {
        config.escopo = novo
        refazer()
    }

    private fun campo(valor: String, exemplo: String, linhas: Int) = EditText(this).apply {
        setText(valor)
        hint = exemplo
        setTextColor(Color.WHITE)
        setHintTextColor(Painel.CLARO)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or if (linhas > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0
        minLines = linhas
        gravity = android.view.Gravity.TOP
    }

    companion object {
        const val CONTAR = "CONTAR"
        const val ATENDER = "ATENDER"
        const val RECADO = "RECADO"
        private const val SEM_IA = "Falta quem pensa"
        private const val CONTAR_MAIS = "Depois de contar, eu ouço você. Diga “sim”, “não”, “os dois” ou “responde que…”. Um “sim” envia a resposta que eu li. Só falo com a tela acesa e desbloqueada. Bloqueado, fica um aviso com os " +
            "botões.\n\nÁudio do WhatsApp eu leio do arquivo que ele guarda no celular, sem abrir a conversa, e toco se você pedir. Se não acho o arquivo, ou em " +
            "outro aplicativo, só dá pelo botão Transcrever, dentro da conversa, e eu pergunto antes. No WhatsApp, ele se liga em Configurações > Conversas.\n\nQuem o atendente já atende fica com ele. Grupos, bancos e códigos ficam de fora.\n\nA mensagem, os seus aplicativos, rotinas, " +
            "preferências e últimas escolhas vão para a IA. As escolhas ficam guardadas só neste celular."
    }
}
