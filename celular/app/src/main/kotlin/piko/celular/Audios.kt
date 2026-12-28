package piko.celular

import android.Manifest
import android.annotation.TargetApi
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import piko.nucleo.AudioGuardado
import piko.nucleo.Notificacao
import piko.nucleo.TAXA
import piko.nucleo.duracao
import piko.nucleo.eAudio
import piko.nucleo.qualAudio
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * O áudio que chegou, direto do arquivo que o aplicativo de conversa guardou. Assim a conversa não abre, a tela dela não muda, e quem mandou não
 * vê que foi lido. Só leio esta pasta quando um áudio chega de quem ela me pediu para contar.
 */
object Audios {
    private const val JANELA = 60_000L
    private const val MAIOR = 300 // segundos

    private val principal = Handler(Looper.getMainLooper())
    private val chegaram = mutableMapOf<String, Pair<Long, Int?>>() // em que conversas chegou áudio há pouco, e quanto dura
    private val usados = LinkedHashSet<String>()

    /** Por que não deu, para a pessoa e para o registro. */
    class SemArquivo(motivo: String) : Exception(motivo)

    fun podeLer() = Environment.isExternalStorageManager()

    /** Toda notificação passa aqui, até de quem ela não escolheu: dois áudios quase juntos se confundem. */
    fun viu(n: Notificacao) = synchronized(chegaram) {
        val agora = SystemClock.elapsedRealtime()
        chegaram.values.removeIf { agora - it.first > JANELA }
        if (eAudio(n)) chegaram[n.origem.toString()] = agora to duracao(n)
    }

    /** O arquivo do áudio desta notificação. Espera um pouco, porque ele pode ainda estar baixando. */
    fun achar(n: Notificacao): File {
        if (!podeLer()) throw SemArquivo("falta a permissão Arquivos")
        if (pastas(n.app.pacote).isEmpty()) throw SemArquivo("não achei a pasta de áudios do ${n.app.nome}")
        repeat(10) {
            val outros = synchronized(chegaram) { chegaram.filterKeys { it != n.origem.toString() }.values.map { it.second } }
            val guardados = pastas(n.app.pacote).flatMap { it.listFiles().orEmpty().toList() }
                .filter { it.isFile && it.length() > 0 && it.lastModified() >= n.quando - JANELA }.map { AudioGuardado(it.path, it.lastModified(), segundos(it)) }
            val achado = synchronized(usados) { qualAudio(n, guardados, usados, outros)?.also { usados += it.caminho; if (usados.size > 100) usados.remove(usados.first()) } }
            if (achado != null) return File(achado.caminho)
            Thread.sleep(1_000)
        }
        throw SemArquivo("não deu para saber qual arquivo é o deste áudio")
    }

    /** Dentro de Android/media/<aplicativo>/<nome>/Media/<nome> Voice Notes, e as duas pastas de semana mais novas. */
    private fun pastas(pacote: String): List<File> {
        fun dentro(de: File) = de.listFiles { f -> f.isDirectory }.orEmpty().toList()
        return dentro(File(Environment.getExternalStorageDirectory(), "Android/media/$pacote")).flatMap { dentro(File(it, "Media")) }
            .filter { it.name.endsWith("Voice Notes") }.flatMap { vozes -> dentro(vozes).sortedByDescending { it.lastModified() }.take(2) + vozes }
    }

    private fun segundos(arquivo: File): Int = MediaMetadataRetriever().let { leitor ->
        try {
            leitor.setDataSource(arquivo.path)
            ((leitor.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) / 1000).toInt()
        } catch (_: RuntimeException) {
            0 // ainda está baixando
        } finally {
            leitor.release()
        }
    }

    // --- virar texto ---

    /** O que foi falado, ou null se não deu para entender. Não pode ser chamado da linha principal. */
    fun transcrever(contexto: Context, arquivo: File): String? {
        if (Build.VERSION.SDK_INT < Escuta.ANDROID || contexto.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null
        val quem = Escuta.entendedor(contexto) ?: return null
        val dura = segundos(arquivo).takeIf { it in 1..MAIOR } ?: return null
        Escuta.emprestar(true) // quem entende só atende um de cada vez
        try {
            entender(contexto, quem, arquivo, dura, noTempo = false)?.let { return it }
            if (dura > 60) return null
            Thread.sleep(1_500) // podia estar ocupado, ou não aguentar o som mais depressa do que se fala
            return entender(contexto, quem, arquivo, dura, noTempo = true)
        } finally {
            Escuta.emprestar(false)
        }
    }

    @TargetApi(Escuta.ANDROID)
    private fun entender(contexto: Context, quem: ComponentName, arquivo: File, dura: Int, noTempo: Boolean): String? {
        val (le, escreve) = ParcelFileDescriptor.createPipe()
        val partes = mutableListOf<String>() // só na linha principal, até acabar
        val acabou = CountDownLatch(1)
        var ouvido: SpeechRecognizer? = null
        principal.post {
            ouvido = SpeechRecognizer.createSpeechRecognizer(contexto, quem).also {
                it.setRecognitionListener(Anota(partes, acabou))
                it.startListening(Escuta.pedido(contexto, le).putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE))
            }
        }
        thread(name = "audio-som") {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(escreve).use { decifrar(arquivo, it, noTempo) }
            } catch (_: IOException) {
                // quem entende já parou de ler
            } catch (_: RuntimeException) {
                // um arquivo que este Android não sabe tocar
            }
        }
        acabou.await(dura * 2L + 20, TimeUnit.SECONDS)
        val pronto = CountDownLatch(1)
        var texto = ""
        principal.post {
            texto = partes.joinToString(" ").trim()
            ouvido?.destroy()
            le.close()
            pronto.countDown()
        }
        pronto.await(5, TimeUnit.SECONDS)
        return texto.ifEmpty { null }
    }

    /** Junta os pedaços: um áudio comprido vem em várias frases. */
    private class Anota(private val partes: MutableList<String>, private val acabou: CountDownLatch) : RecognitionListener {
        private fun mais(dados: Bundle?) {
            dados?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() && acabou.count > 0 }?.let(partes::add)
        }

        override fun onSegmentResults(dados: Bundle) = mais(dados)

        override fun onEndOfSegmentedSession() = acabou.countDown()

        override fun onResults(dados: Bundle?) {
            mais(dados)
            acabou.countDown()
        }

        override fun onError(codigo: Int) {
            if (BuildConfig.DEBUG) Espiao.escutou("áudio: erro $codigo", true)
            acabou.countDown()
        }

        override fun onReadyForSpeech(dados: Bundle?) = Unit

        override fun onBeginningOfSpeech() = Unit

        override fun onRmsChanged(db: Float) = Unit

        override fun onBufferReceived(som: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onPartialResults(dados: Bundle?) = Unit

        override fun onEvent(tipo: Int, dados: Bundle?) = Unit
    }

    /** Do arquivo para o som cru que o reconhecimento lê: um canal, 16 mil amostras por segundo. */
    private fun decifrar(arquivo: File, saida: OutputStream, noTempo: Boolean) {
        val leitor = MediaExtractor()
        var decifra: MediaCodec? = null
        try {
            leitor.setDataSource(arquivo.path)
            val faixa = (0 until leitor.trackCount).first { leitor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
            leitor.selectTrack(faixa)
            val formato = leitor.getTrackFormat(faixa)
            decifra = MediaCodec.createDecoderByType(formato.getString(MediaFormat.KEY_MIME)!!).apply { configure(formato, null, null, 0); start() }
            var taxa = formato.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var canais = formato.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val dados = MediaCodec.BufferInfo()
            var leuTudo = false
            var resto = 0 // o que falta para a próxima amostra que sai
            var soma = 0L
            var juntas = 0
            var sairam = 0L
            val comeco = SystemClock.elapsedRealtime()
            while (true) {
                if (!leuTudo) {
                    val onde = decifra.dequeueInputBuffer(10_000)
                    if (onde >= 0) {
                        val quanto = leitor.readSampleData(decifra.getInputBuffer(onde)!!, 0)
                        leuTudo = quanto < 0
                        decifra.queueInputBuffer(onde, 0, maxOf(quanto, 0), maxOf(leitor.sampleTime, 0), if (leuTudo) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        leitor.advance()
                    }
                }
                val onde = decifra.dequeueOutputBuffer(dados, 10_000)
                if (onde == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    taxa = decifra.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    canais = decifra.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
                if (onde < 0) continue
                val som = decifra.getOutputBuffer(onde)!!.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                val pronto = ByteBuffer.allocate(som.remaining() * 2 * maxOf(1, TAXA / taxa + 1)).order(ByteOrder.LITTLE_ENDIAN)
                while (som.remaining() >= canais) {
                    var amostra = 0
                    repeat(canais) { amostra += som.get() }
                    soma += amostra / canais
                    juntas++
                    resto += TAXA
                    if (resto < taxa) continue
                    val media = (soma / juntas).toShort()
                    while (resto >= taxa) {
                        pronto.putShort(media)
                        resto -= taxa
                    }
                    soma = 0
                    juntas = 0
                }
                decifra.releaseOutputBuffer(onde, false)
                saida.write(pronto.array(), 0, pronto.position())
                sairam += pronto.position() / 2
                val adiantado = sairam * 1000 / TAXA - (SystemClock.elapsedRealtime() - comeco)
                if (noTempo && adiantado > 0) Thread.sleep(adiantado)
                if (dados.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
            saida.write(ByteArray(TAXA)) // meio segundo de silêncio, para a última palavra não sair cortada
        } finally {
            decifra?.release()
            leitor.release()
        }
    }

    // --- tocar ---

    private var tocando: MediaPlayer? = null
    private var aoAcabar: (() -> Unit)? = null
    private var foco: AudioFocusRequest? = null

    /** Toca o original. Só na linha principal. Tocar outro, ou o mesmo de novo, começa do zero. */
    fun tocar(contexto: Context, arquivo: File, fim: () -> Unit = {}) {
        parar(contexto)
        val jeito = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val novo = MediaPlayer()
        try {
            novo.setAudioAttributes(jeito)
            novo.setDataSource(arquivo.path)
            novo.setOnCompletionListener { acabou(contexto) }
            novo.setOnErrorListener { _, _, _ -> acabou(contexto); true }
            novo.prepare()
        } catch (_: IOException) {
            novo.release() // ela apagou o áudio
            return fim()
        }
        tocando = novo
        aoAcabar = fim
        foco = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(jeito).build().also { contexto.getSystemService(AudioManager::class.java).requestAudioFocus(it) }
        novo.start()
        if (BuildConfig.DEBUG) Espiao.disse("tocando o áudio")
    }

    private fun acabou(contexto: Context) {
        val fim = aoAcabar
        parar(contexto)
        fim?.invoke()
    }

    fun parar(contexto: Context) {
        tocando?.release()
        tocando = null
        aoAcabar = null
        foco?.let { contexto.getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        foco = null
    }
}
