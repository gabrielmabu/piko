package piko.celular

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import piko.nucleo.TELA_INICIAL

/** O serviço que o Android liga quando a pessoa permite. Sem ele, o Piko não vê nem toca em nada. */
class PikoServico : AccessibilityService() {
    var atendimento: Atendimento? = null
        private set
    private var cheguei = false // já vi quem estava na frente quando me ligaram
    private val principal = Handler(Looper.getMainLooper())
    private val fechaPagina = Runnable(::fecharPagina)
    private var deixada: Pagina? = null // a minha tela que vi com a inicial na frente, uma vez

    override fun onServiceConnected() {
        atendimento = Atendimento(this).also { it.abrir() }
        vivo = this
        pagina?.refazer()
        olharEmVolta(tentativas = 30)
        if (Pagina.ligando) {
            Pagina.ligando = false
            startActivity(Intent(this, InicioActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /**
     * Quem já está na frente quando me ligam também se anuncia ao Android, e parece ter acabado de abrir. Por isso vejo logo quem é: se depois
     * disso um banco chega à frente, ele abriu agora, me viu ligado, e tem de abrir de novo sem mim.
     */
    private fun olharEmVolta(tentativas: Int, vez: Int = 1, estava: String = "") {
        val pacote = estava.ifEmpty { frente().also { atendimento?.jaAberto(it) } }
        if (vez < 5 || pacote.isEmpty() && vez < tentativas) {
            principal.postDelayed({ olharEmVolta(tentativas, vez + 1, pacote) }, 100)
            return
        }
        cheguei = true
        // Um banco que abriu bem agora pode já ter se anunciado, e eu deixei passar.
        for (espera in listOf(100L, 700L, 2000L)) principal.postDelayed({ atendimento?.abriram(frente()) }, espera)
    }

    override fun onAccessibilityEvent(evento: AccessibilityEvent) {
        val pacote = evento.packageName?.toString().orEmpty()
        if (evento.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            atendimento?.tocaram(pacote, listOfNotNull(evento.contentDescription) + evento.text.filterNotNull())
            return
        }
        atendimento?.celular?.mudou(evento)
        if (evento.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (cheguei) atendimento?.abriram(pacote)
        if (pagina == null) return
        principal.removeCallbacks(fechaPagina) // quem acabou de abrir a minha tela ainda tem a inicial na frente por um instante
        principal.postDelayed(fechaPagina, 500)
    }

    /**
     * A pessoa saiu da minha tela? Quando uma tela minha dá lugar a outra, a inicial também aparece por um instante, e fechar ali levaria a que
     * acabou de abrir. Por isso só fecho se, meio segundo depois, a inicial continua na frente e a minha tela é a mesma.
     */
    private fun fecharPagina() {
        val vista = pagina?.takeIf { noInicio() }
        val saiu = vista != null && vista === deixada
        deixada = vista.takeUnless { saiu }
        if (saiu) vista?.sair() else if (vista != null) principal.postDelayed(fechaPagina, 500)
    }

    /** A pessoa não me quer ligado: só volto quando ela pedir. */
    fun desligar() {
        atendimento?.config?.ligar = false
        disableSelf()
    }

    /** Quem está na frente agora. */
    fun frente() = windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }?.root?.packageName?.toString().orEmpty()

    /** A tela inicial ou a lista de recentes, que é dela, está na frente. */
    private fun noInicio() = atendimento?.celular?.nomes?.de(frente()) == TELA_INICIAL

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(nova: Configuration) {
        super.onConfigurationChanged(nova)
        atendimento?.girou()
    }

    override fun onUnbind(quem: Intent?): Boolean {
        vivo = null
        principal.removeCallbacksAndMessages(null)
        atendimento?.encerrar()
        atendimento = null
        pagina?.refazer()
        return super.onUnbind(quem)
    }

    companion object {
        /** O serviço ligado, ou null. A tela do Piko mostra por aqui se falta ligar. */
        var vivo: PikoServico? = null
            private set

        /** A tela do Piko que a pessoa está vendo. */
        @SuppressLint("StaticFieldLeak") // ela mesma se tira daqui quando some
        var pagina: Pagina? = null

        /** Está ligado nos ajustes do Android? Alguns celulares matam o serviço e deixam a chave como ligada. */
        fun permitido(contexto: Context) = estouEm(contexto, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)

        /** A pessoa escolheu ligar e desligar o Piko segurando os dois botões de volume? Há celular que não deixa ler. */
        fun volumeLiga(contexto: Context) = try {
            estouEm(contexto, "accessibility_shortcut_target_service")
        } catch (_: SecurityException) {
            false
        }

        private fun estouEm(contexto: Context, ajuste: String) = Settings.Secure.getString(contexto.contentResolver, ajuste).orEmpty().split(':')
            .any { ComponentName.unflattenFromString(it) == ComponentName(contexto, PikoServico::class.java) }
    }
}
