package piko.celular

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** Uma tela do próprio Piko: uma coluna de cartões que rola. Ela se monta de novo sempre que aparece. */
abstract class Pagina : Activity() {
    protected lateinit var lista: LinearLayout
    protected var volta = false // a pessoa foi a outra tela resolver algo, e quer encontrar esta quando voltar

    protected val principal = Handler(Looper.getMainLooper())
    private val saiu = Runnable(::sair)
    private var aVista = false

    override fun onCreate(guardado: Bundle?) {
        super.onCreate(guardado)
        vivas += this
        lista = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(28))
        }
        val rola = ScrollView(this).apply {
            isFillViewport = true
            addView(lista)
            // Até o Android 14, quem desvia das barras é o sistema, e o ouvinte abaixo nem é chamado.
            setOnApplyWindowInsetsListener { v, bordas ->
                val b = bordas.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime() or WindowInsets.Type.displayCutout())
                v.setPadding(b.left, b.top, b.right, b.bottom)
                bordas
            }
        }
        setContentView(rola)
    }

    /** Quem abre o Piko quer usar. Se ela fez a liberação, ele se liga, a não ser que ela o tenha desligado pelo menu. */
    override fun onResume() {
        if (PikoServico.vivo == null && Config(this).ligar && Volta.liberada(this)) Volta.ligar(this)
        super.onResume()
        volta = false
        PikoServico.pagina = this // a lista de recentes abre por cima, e esta tela nem para: quem vê isso é o serviço
        refazer()
    }

    override fun onStart() {
        super.onStart()
        aVista = true
        principal.removeCallbacks(saiu)
    }

    /** Ela pode estar voltando agora mesmo, e o Android põe a tela nova no lugar desta. Espero um instante: se voltou, não há o que fechar. */
    override fun onStop() {
        super.onStop()
        aVista = false
        if (PikoServico.pagina === this) PikoServico.pagina = null
        principal.postDelayed(saiu, 500)
    }

    /**
     * Em alguns celulares, fechar um aplicativo na lista de recentes mata tudo o que é dele, e o mascote iria junto.
     * Por isso o Piko sai dessa lista assim que a pessoa deixa a tela dele.
     */
    fun sair() {
        val apagou = !getSystemService(PowerManager::class.java).isInteractive
        val outra = vivas.any { it !== this && it.aVista && !it.isFinishing }
        if (outra || volta || apagou || isFinishing || isDestroyed || isChangingConfigurations) return
        // Cada uma fecha a si mesma, e a última leva a tarefa. Fechar a tarefa de uma vez levaria a tela nova, que ela já pediu e ainda não abriu.
        vivas.filter { !it.isFinishing }.reversed().forEach { it.finishAndRemoveTask() }
    }

    override fun onDestroy() {
        vivas -= this
        super.onDestroy()
    }

    fun refazer() {
        lista.removeAllViews()
        montar()
    }

    protected abstract fun montar()

    protected fun quadro(montar: LinearLayout.() -> Unit) {
        val quadro = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = fundo(Painel.CARTAO, dp(20))
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        quadro.montar()
        lista.addView(quadro, embaixo(10))
    }

    /** Um cartão com o nome, a explicação e os botões. O primeiro é o que faz; o tom dele é o de sempre quando não falta nada. */
    protected fun etapa(nome: String, explica: String, falta: Boolean, vararg botoes: Pair<String, () -> Unit>, pronta: Boolean = false) = quadro {
        addView(texto(if (pronta) "$nome  ✓" else nome, 18f, forte = true, cor = if (pronta) Mascote.LIMAO else Color.WHITE))
        addView(texto(explica, 16f, cor = Painel.CLARO).apply { setPadding(0, dp(4), 0, 0) })
        botoes.forEachIndexed { n, (rotulo, faz) ->
            addView(pilula(rotulo, forte = falta && n == 0).apply { setOnClickListener { faz() } }, embaixo(if (n == 0) 14 else 8))
        }
    }

    // --- as peças que deixam a tela curta ---

    private val abertas = mutableSetOf<String>() // o que ela abriu nesta tela, para continuar aberto quando eu a refaço

    protected enum class Tom(val cor: Int) { LIGADO(Mascote.LIMAO), NEUTRO(Painel.CLARO), FALTA(Color.parseColor("#FFC46B")) }

    /** O nome da tela, com a volta ao lado, e no máximo uma frase. */
    protected fun cabeca(nome: String, frase: String = "") {
        val topo = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val volta = texto("‹", 34f).apply {
            contentDescription = "Voltar"
            gravity = Gravity.CENTER
            background = toque()
            setOnClickListener { finish() }
        }
        topo.addView(volta, LinearLayout.LayoutParams(dp(48), dp(48)))
        topo.addView(texto(nome, 24f, forte = true), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(4) })
        lista.addView(topo)
        if (frase.isNotEmpty()) lista.addView(texto(frase, 16f, cor = Painel.CLARO), embaixo(4))
    }

    /** Várias linhas num cartão só, com um nome por cima. */
    protected fun grupo(nome: String, montar: LinearLayout.() -> Unit) {
        if (nome.isNotEmpty()) lista.addView(texto(nome, 14f, cor = Painel.CLARO, forte = true), embaixo(20).apply { marginStart = dp(6) })
        val cartao = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = fundo(Painel.CARTAO, dp(20))
            clipToOutline = true
        }
        cartao.montar()
        lista.addView(cartao, embaixo(8))
    }

    /** Uma linha: o que é, como está e, se der, para que serve. */
    protected fun LinearLayout.linha(nome: String, estado: String, tom: Tom = Tom.NEUTRO, para: String = "", seta: Boolean = true, faz: (() -> Unit)?) {
        val linha = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(18), dp(10), dp(14), dp(10))
            tag = nome
            if (faz != null) {
                background = toque()
                setOnClickListener { faz() }
            }
        }
        val escrito = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        escrito.addView(texto(nome, 17f))
        if (para.isNotEmpty()) escrito.addView(texto(para, 14f, cor = Painel.CLARO))
        linha.addView(escrito, LinearLayout.LayoutParams(0, -2, 1f))
        if (estado.isNotEmpty()) linha.addView(texto(estado, 14f, cor = tom.cor).apply { gravity = Gravity.END; maxWidth = dp(150) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        if (faz != null && seta) linha.addView(texto("›", 22f, cor = Painel.CLARO), LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        addView(linha, LinearLayout.LayoutParams(-1, -2))
    }

    /** Um assunto fechado, com o resumo à vista. Abre com um toque, sem refazer a tela: o que ela escreveu em outro continua lá. */
    protected fun dobra(nome: String, estado: String = "", tom: Tom = Tom.NEUTRO, montar: LinearLayout.() -> Unit) = grupo("") {
        val dentro = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), 0, dp(18), dp(16))
        }
        dentro.montar()
        val seta = texto("", 14f, cor = Painel.CLARO)
        linha(nome, estado, tom, seta = false) { abreEFecha(nome, dentro, seta) }
        (getChildAt(0) as LinearLayout).addView(seta, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) })
        mostrar(nome, dentro, seta)
        addView(dentro)
    }

    /** A explicação comprida, só para quem quer. */
    protected fun LinearLayout.mais(explica: String) {
        val escrito = texto(explica, 15f, cor = Painel.CLARO)
        val seta = texto("", 14f, cor = Painel.CLARO)
        val nome = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            addView(texto("Saiba mais", 15f, cor = Painel.CLARO, forte = true))
            addView(seta, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
            setOnClickListener { abreEFecha(explica, escrito, seta) }
        }
        mostrar(explica, escrito, seta)
        addView(nome)
        addView(escrito)
    }

    private fun abreEFecha(qual: String, dentro: View, seta: TextView) {
        if (!abertas.remove(qual)) abertas += qual
        mostrar(qual, dentro, seta)
    }

    private fun mostrar(qual: String, dentro: View, seta: TextView) {
        val aberta = qual in abertas
        dentro.visibility = if (aberta) View.VISIBLE else View.GONE
        seta.text = if (aberta) "▴" else "▾"
        seta.contentDescription = if (aberta) "aberto" else "fechado"
    }

    /** O botão de ligar e desligar que ocupa a linha toda. */
    protected fun chave(nome: String, ligada: Boolean, faz: (Boolean) -> Unit) = Switch(this).apply {
        text = nome
        isChecked = ligada
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        minHeight = dp(48)
        setOnCheckedChangeListener { _, sim -> faz(sim) }
    }

    protected class Passo(val nome: String, val explica: String, val botao: Pair<String, () -> Unit>? = null, val mais: String = "", val outro: Pair<String, () -> Unit>? = null)

    /** Um passo por tela. O número fica guardado: voltar pelo ícone do Piko abre no mesmo lugar. */
    protected fun guia(qual: String, passos: List<Passo>, fim: () -> Unit) {
        val guardado = getSharedPreferences("piko", MODE_PRIVATE)
        val n = guardado.getInt("guia $qual", 0).coerceIn(0, passos.lastIndex)
        val passo = passos[n]
        fun ir(para: Int) {
            guardado.edit().putInt("guia $qual", para).apply()
            refazer()
        }
        val tracos = LinearLayout(this)
        passos.indices.forEach { i ->
            tracos.addView(View(this).apply { background = fundo(if (i <= n) Mascote.LIMAO else Painel.CARTAO, dp(3)) }, LinearLayout.LayoutParams(0, dp(6), 1f).apply { if (i > 0) marginStart = dp(6) })
        }
        lista.addView(tracos, embaixo(16))
        quadro {
            addView(texto("Passo ${n + 1} de ${passos.size}", 14f, cor = Painel.CLARO))
            addView(texto(passo.nome, 21f, forte = true), embaixo(4))
            addView(texto(passo.explica, 17f, cor = Painel.CLARO), embaixo(8))
            passo.botao?.let { (rotulo, faz) -> addView(pilula(rotulo, forte = true).apply { setOnClickListener { faz() } }, embaixo(16)) }
            passo.outro?.let { (rotulo, faz) -> addView(pilula(rotulo, forte = false).apply { setOnClickListener { faz() } }, embaixo(8)) }
            if (passo.mais.isNotEmpty()) mais(passo.mais)
        }
        val pe = LinearLayout(this)
        if (n > 0) pe.addView(pilula("Voltar", forte = false).apply { setOnClickListener { ir(n - 1) } }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(10) })
        val ultimo = n == passos.lastIndex
        pe.addView(pilula(if (ultimo) "Terminei" else "Próximo", forte = passo.botao == null).apply { setOnClickListener { if (ultimo) fim() else ir(n + 1) } }, LinearLayout.LayoutParams(0, -2, 1f))
        lista.addView(pe, embaixo(12))
    }

    private fun toque() = RippleDrawable(ColorStateList.valueOf(Color.argb(60, 255, 255, 255)), null, ColorDrawable(Color.WHITE))

    protected fun abrir(tela: Class<out Pagina>, parte: String = "") = abrir(Intent(this, tela).putExtra("parte", parte))

    protected fun abrir(pedido: Intent) {
        volta = true
        try {
            startActivity(pedido)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS)) // alguns fabricantes tiram a página direta: a geral existe em todos
        } catch (_: SecurityException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    // --- o que mais de uma tela pede ao Android ---

    protected fun tem(permissao: String) = checkSelfPermission(permissao) == PackageManager.PERMISSION_GRANTED

    protected fun pedir(permissao: String) {
        volta = true
        // O Android só dá o lugar exato a quem pede os dois juntos.
        val junto = if (permissao == Manifest.permission.ACCESS_FINE_LOCATION) arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION) else emptyArray()
        requestPermissions(arrayOf(permissao) + junto, 1)
    }

    /** A pessoa acabou de permitir isto. */
    protected open fun permitiram(permissao: String) = Unit

    override fun onRequestPermissionsResult(codigo: Int, permissoes: Array<String>, respostas: IntArray) {
        // Depois de dois “não”, o Android para de perguntar: só dá para liberar na página do aplicativo.
        val negou = respostas.isNotEmpty() && respostas[0] != PackageManager.PERMISSION_GRANTED
        if (negou && !shouldShowRequestPermissionRationale(permissoes[0])) abrir(paginaDoAplicativo())
        refazer()
        if (respostas.isNotEmpty() && !negou) permitiram(permissoes[0])
    }

    protected fun notificacoes() = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, OuvinteServico.componente(this).flattenToString())

    protected fun ajuste(nome: String) = Settings.Global.getInt(contentResolver, nome, 0) == 1

    protected fun paginaDoAplicativo() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))

    protected fun abrirAcessibilidade() {
        ligando = true
        // O Android puro usa isto para mostrar onde o Piko está na lista. Os outros ignoram.
        val eu = ComponentName(this, PikoServico::class.java).flattenToString()
        val realce = Bundle().apply { putString(":settings:fragment_args_key", eu) }
        abrir(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).putExtra(":settings:fragment_args_key", eu).putExtra(":settings:show_fragment_args", realce))
    }

    protected fun ajudaDaAcessibilidade() = quadro {
        addView(texto("Apareceu “configuração restrita”?", 17f, forte = true))
        addView(
            texto(
                "O Android trava isso em aplicativo que não veio da loja. Abra a página do Piko, toque nos três pontinhos no alto e em " +
                    "“Permitir configurações restritas”. A opção só aparece depois de você tentar ligar uma vez.",
                16f, cor = Painel.CLARO,
            ).apply { setPadding(0, dp(4), 0, 0) },
        )
        addView(pilula("Abrir a página do Piko", forte = false).apply { setOnClickListener { abrir(paginaDoAplicativo()) } }, embaixo(14))
    }

    protected fun embaixo(n: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(n) }

    protected fun texto(texto: String, tamanho: Float, cor: Int = Color.WHITE, forte: Boolean = false) = TextView(this).apply {
        text = texto
        setTextColor(cor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, tamanho)
        if (forte) typeface = Typeface.DEFAULT_BOLD
    }

    companion object {
        /** A pessoa saiu daqui para ligar o serviço, e quer voltar quando ele ligar. */
        var ligando = false

        /** As telas do Piko que existem agora, da mais antiga para a mais nova. */
        @SuppressLint("StaticFieldLeak") // cada uma se tira daqui quando acaba
        private val vivas = mutableListOf<Pagina>()
    }
}
