package piko.celular

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import piko.nucleo.CLAUDE_DO_CELULAR
import piko.nucleo.INSTRUCOES_DA_TAREFA
import piko.nucleo.Linha
import piko.nucleo.Tarefa
import piko.nucleo.chaveDoClaude

/** O que as telas do Claude têm em comum: abrir uma página do site e copiar algo para colar nela. */
abstract class PaginaDoClaude : Pagina() {
    /** O aplicativo do Claude pode pegar os endereços do site dele, e lá não há esta página. Por isso abro no navegador. */
    protected fun abrirSite(pagina: String) {
        fun site(endereco: String) = Intent(Intent.ACTION_VIEW, Uri.parse(endereco)).addCategory(Intent.CATEGORY_BROWSABLE)
        val navegador = packageManager.resolveActivity(site("https://example.com"), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        abrir(site(pagina).apply { if (navegador != null && navegador != "android") setPackage(navegador) })
    }

    protected fun copiar(aviso: String, texto: String, secreto: Boolean = false) {
        val copia = ClipData.newPlainText("Piko", texto)
        if (secreto) copia.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(copia)
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, aviso, Toast.LENGTH_SHORT).show() // do Android 13 em diante, ele mesmo avisa
    }
}

/** Liga o Claude do plano da pessoa a este celular, um passo por tela. */
class ConectorActivity : PaginaDoClaude() {
    private lateinit var config: Config
    private lateinit var chave: String
    private val endereco get() = "${config.ponte}/mcp"
    private var deNovo = false // já está ligado, e ela quer ver os passos

    override fun montar() {
        config = Config(this)
        chave = chaveDoClaude(config.segredo())
        cabeca("Ligar o Claude a mim", if (config.claudeVeio) "" else "Usa o seu plano, até o grátis. Sem cobrança à parte.")
        comoEsta()
        if (!config.claudeVeio || deNovo) passos()
        else dobra("Ver os passos de novo") { addView(pilula("Mostrar", forte = false).apply { setOnClickListener { deNovo = true; refazer() } }) }
        if (config.claudeVeio) grupo("") {
            val pronta = config.tarefa.pronta
            linha("Me chamar sozinho", if (pronta) "ligado" else "falta ligar", if (pronta) Tom.LIGADO else Tom.FALTA, "O código e o endereço da tarefa.") { abrir(TarefaActivity::class.java) }
        }
        dobra("A chave deste celular") {
            addView(texto("Quem tem a chave usa o seu celular. Não mande para ninguém. Se escapar, troque.", 16f, cor = Painel.CLARO))
            addView(pilula("Trocar a chave", forte = false).apply { setOnClickListener { trocar() } }, embaixo(12))
            mais(
                "Ela só serve enquanto eu estiver ligado, com a tela acesa, e sempre com você vendo.\n\nO que o Claude lê na tela passa pela ponte, um serviço na " +
                    "internet que não guarda nada, e vai para a sua conta do Claude.",
            )
        }
    }

    private fun comoEsta() {
        val atendimento = PikoServico.vivo?.atendimento
        val linha = atendimento?.linha ?: Linha.DESLIGADA
        val pronto = linha == Linha.LIGADA && config.claudeVeio
        val (titulo, explica) = when {
            atendimento == null -> "Falta me ligar" to "Volte à primeira tela e siga o que falta."
            linha == Linha.SEM_PONTE -> "Não achei a ponte" to "Confira a internet do celular. Eu continuo tentando."
            linha != Linha.LIGADA -> "Acordando a ponte…" to "Leva até um minuto."
            pronto -> "O Claude já me achou" to "É só pedir na conversa com ele. Deixe o celular desbloqueado: com a tela apagada, eu não atendo."
            else -> "A ponte está pronta" to "Agora siga os passos, uma vez só."
        }
        etapa(titulo, explica, false, pronta = pronto)
    }

    private fun passos() = guia(
        "conector",
        listOf(
            Passo(
                "Abra os conectores do Claude", "Entre com a conta do seu plano. Depois volte aqui.", "Abrir a página" to { abrirSite(CONECTORES) },
                "É uma página do site claude.ai, e não do aplicativo. Num computador é mais fácil, mas dá por aqui também.", "Mandar para o computador" to ::mandar,
            ),
            Passo("Adicione um conector", "Escolha o personalizado. O nome é Piko, e o endereço é o que eu copio.", "Copiar o endereço" to { copiar("Endereço copiado", endereco) }, "O endereço é $endereco"),
            Passo(
                "Cole a chave", "Em “Método de login”, escolha “Chave de API” e cole.", "Copiar a chave" to { copiar("Chave copiada", chave, secreto = true) },
                "Em inglês, é Authentication e API key. Deixe o “Enviar como” do jeito que está. Esta chave é uma senha que eu criei aqui, e não custa nada.\n\nSe " +
                    "essa opção não aparecer, escolha entrar sem login (No sign-in) e, em “Outras opções” (Advanced), adicione um cabeçalho extra (Request " +
                    "headers) de nome x-api-key, com a chave no valor.",
            ),
            Passo(
                "Deixe sempre permitido", "Na página do conector, em “Permissões”, escolha “Sempre permitir” em todos os grupos.",
                mais = "Em inglês, é Tool permissions e Always allow. Sem isso, o Claude para a cada toque e espera você na outra tela. Antes de enviar, pagar ou " +
                    "apagar, quem pergunta sou eu, aqui.",
            ),
            Passo("Peça no Claude", "Numa conversa nova, toque no + e veja se o Piko está ligado. Depois peça: “abre o WhatsApp”.", "Abrir o Claude" to ::abrirClaude),
        ),
        ::finish,
    )

    private fun abrirClaude() {
        packageManager.getLaunchIntentForPackage(CLAUDE_DO_CELULAR)?.let { return abrir(it) }
        Toast.makeText(this, "Não achei o aplicativo do Claude neste celular.", Toast.LENGTH_LONG).show()
    }

    private fun mandar() {
        val texto = "Conector do Piko\nPágina: $CONECTORES\nNome: Piko\nEndereço: $endereco\nChave: $chave\nA chave é só sua: apague esta mensagem depois de usar."
        abrir(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, texto), "Mandar para o seu computador"))
    }

    private fun trocar() {
        AlertDialog.Builder(this).setTitle("Trocar a chave?")
            .setMessage("A antiga para de funcionar agora. Para o Claude voltar a me achar, remova o Piko dos conectores e adicione de novo, com a chave nova.")
            .setPositiveButton("Trocar") { _, _ ->
                config.segredo(novo = true)
                PikoServico.vivo?.atendimento?.trocarSegredo()
                refazer()
            }.setNegativeButton("Cancelar", null).show()
    }

    private companion object {
        const val CONECTORES = "https://claude.ai/customize/connectors"
    }
}

/** A tarefa que deixa o Piko chamar o Claude sozinho: quando a pessoa fala com ele, e quando chega uma mensagem. */
class TarefaActivity : PaginaDoClaude() {
    private lateinit var config: Config

    override fun montar() {
        config = Config(this)
        val tarefa = config.tarefa
        cabeca("Me chamar sozinho", if (tarefa.pronta) "" else "Para o Claude acordar quando você fala comigo ou chega uma mensagem. Precisa do plano Pro ou maior.")
        if (tarefa.pronta) {
            val como = if (config.boneco) "Toque no boneco e fale." else "Mostre o boneco ou ligue “Chamar pelo nome”, em Voz e boneco."
            etapa("Pode falar comigo", "$como O Claude leva um tempo para começar.", false, "Esquecer" to { guardar(Tarefa("", "")) }, pronta = true)
            return
        }
        guia(
            "tarefa",
            listOf(
                Passo("Copie as instruções", "É o texto que diz ao Claude como usar este celular.", "Copiar as instruções" to { copiar("Instruções copiadas", INSTRUCOES_DA_TAREFA) }),
                Passo("Crie a tarefa", "Na página, crie uma tarefa nova. O nome é Piko. Cole as instruções.", "Abrir as tarefas" to { abrirSite(TAREFAS) }),
                Passo(
                    "Escolha API", "No gatilho, escolha API. Em Conectores, deixe só o Piko. Em Notificações, desligue. Depois toque em Criar.",
                    mais = "Conectores e Notificações ficam em Configurações avançadas. Com as notificações ligadas, o Claude avisaria a cada mensagem que chega. Se pedir um " +
                        "repositório, escolha um seu: ele não é usado.\n\nEm inglês: Trigger, Connectors, Notifications, Advanced settings e Create.",
                ),
                Passo("Traga o código", if (tarefa.ficha.isEmpty()) "Ele aparece uma vez só, depois de criar (API token). Copie, volte aqui e cole." else "Já tenho o código  ✓", "Colar o código" to ::colar, "Ele funciona como uma senha: não mande para ninguém."),
                Passo("Traga o endereço", if (tarefa.endereco.isEmpty()) "Abra a tarefa para editar. No gatilho API, copie o endereço (Fire URL). Volte aqui e cole." else "Já tenho o endereço  ✓", "Colar o endereço" to ::colar),
            ),
        ) { Toast.makeText(this, "Ainda falta ${if (tarefa.ficha.isEmpty()) "o código" else "o endereço"}.", Toast.LENGTH_LONG).show() }
    }

    private fun colar() {
        val copiado = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        val antes = config.tarefa
        val nova = antes.com(copiado)
        if (nova.endereco == antes.endereco && nova.ficha == antes.ficha) {
            return Toast.makeText(this, "O que está copiado não é o código nem o endereço da tarefa.", Toast.LENGTH_LONG).show()
        }
        guardar(nova)
    }

    private fun guardar(tarefa: Tarefa) {
        config.tarefa = tarefa
        val passo = if (tarefa.pronta || tarefa.ficha.isEmpty() && tarefa.endereco.isEmpty()) 0 else if (tarefa.ficha.isEmpty()) 3 else 4
        getSharedPreferences("piko", MODE_PRIVATE).edit().putInt("guia tarefa", passo).apply()
        PikoServico.vivo?.atendimento?.mostrarBoneco() // com a tarefa pronta, ele passa a servir para alguma coisa
        refazer()
    }

    private companion object {
        const val TAREFAS = "https://claude.ai/code/routines"
    }
}
