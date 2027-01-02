package com.jonjonesbr.audiobookgen.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.jonjonesbr.audiobookgen.R
import com.jonjonesbr.audiobookgen.domain.EstadoDownload
import com.jonjonesbr.audiobookgen.domain.fracaoAgregada
import com.jonjonesbr.audiobookgen.ui.DownloadCentralActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Mantém o processo vivo e mostra UMA notificação agregada enquanto a [DownloadCentral] baixa pacotes.
 * O trabalho roda na central; aqui há só a notificação, o "Pausar tudo" e o aviso de fim.
 */
class DownloadService : Service() {

    companion object {
        private const val TAG = "DownloadService"
        private const val CHANNEL_ID = "lylyreader_downloads"
        // IDs únicos no app (ver ConversionNotificationManager): repetidos, a notificação de um serviço apagava ou
        // sobrescrevia a de outro (ex.: o "concluído" do download por cima do progresso da conversão).
        private const val NOTIF_ID = 1004
        private const val NOTIF_ID_FIM = 1010
        private const val ACTION_PAUSAR_TUDO = "com.jonjonesbr.audiobookgen.DOWNLOADS_PAUSAR_TUDO"
        private const val WAKELOCK_TIMEOUT_MS = 21_600_000L // 6 horas

        fun start(context: Context) {
            val intent = Intent(context, DownloadService::class.java)
            // Pode ser recusado se o app estiver em 2º plano sem permissão para iniciar serviço.
            runCatching {
                context.startForegroundService(intent)
            }.onFailure { e ->
                android.util.Log.w(TAG, "Recusa ao iniciar DownloadService em primeiro plano", e)
                com.jonjonesbr.audiobookgen.util.CrashLogWriter.log(e, "DownloadService.start")
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var observeJob: Job? = null
    private val vistosBaixando = mutableSetOf<String>()
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSAR_TUDO) {
            DownloadCentral.pausarTodos(this)
            return START_NOT_STICKY
        }
        criarCanal()
        adquirirLocks()
        iniciarEmPrimeiroPlano(montar(emptyMap()))
        observeJob?.cancel()
        observeJob = scope.launch {
            DownloadCentral.andamento.collect { mapa ->
                vistosBaixando += mapa.filterValues { it.estado == EstadoDownload.BAIXANDO }.keys
                if (!DownloadCentral.temAtividade()) {
                    notificarFim(mapa)
                    liberarLocks()
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    getSystemService(NotificationManager::class.java).notify(NOTIF_ID, montar(mapa))
                }
            }
        }
        return START_NOT_STICKY
    }

    // Android 15+: limite de tempo do dataSync atingido. Pausa os downloads (a central não
    // consegue seguir sem processo em primeiro plano) e encerra o serviço. Não é decisão da pessoa.
    override fun onTimeout(startId: Int, fgsType: Int) {
        DownloadCentral.pausarTodosDoSistema(this)
        liberarLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        observeJob?.cancel()
        scope.cancel()
        liberarLocks()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun adquirirLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(PowerManager::class.java)
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LylyReader:Download")
                ?.apply { setReferenceCounted(false) }
        }
        wakeLock?.takeIf { !it.isHeld }?.acquire(WAKELOCK_TIMEOUT_MS)
        if (wifiLock == null) {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            val modo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(modo, "LylyReader:DownloadWifi")
                ?.apply { setReferenceCounted(false) }
        }
        wifiLock?.takeIf { !it.isHeld }?.acquire()
    }

    private fun liberarLocks() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
    }

    private fun iniciarEmPrimeiroPlano(notificacao: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notificacao, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIF_ID, notificacao)
        }
    }

    private fun montar(mapa: Map<String, AndamentoDownload>): Notification {
        val abrir = PendingIntent.getActivity(
            this, 0, Intent(this, DownloadCentralActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val pausar = PendingIntent.getService(
            this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_PAUSAR_TUDO),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val baixando = mapa.values.filter { it.estado == EstadoDownload.BAIXANDO }
        val naFila = mapa.values.count { it.estado == EstadoDownload.NA_FILA }
        val fracao = fracaoAgregada(baixando.map { it.bytes to it.total })
        val texto = if (fracao == null) {
            getString(R.string.dl_notif_iniciando)
        } else {
            getString(R.string.dl_notif_texto, (fracao * 100).toInt(), baixando.size, naFila)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(getString(R.string.dl_notif_titulo))
            .setContentText(texto)
            .setProgress(100, ((fracao ?: 0f) * 100).toInt(), fracao == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(abrir)
            .addAction(android.R.drawable.ic_media_pause, getString(R.string.dl_notif_pausar_tudo), pausar)
            .build()
    }

    private fun notificarFim(mapa: Map<String, AndamentoDownload>) {
        val terminados = vistosBaixando.mapNotNull { mapa[it]?.estado }
        vistosBaixando.clear()
        val falha = terminados.any { it == EstadoDownload.ERRO }
        val texto = when {
            falha -> getString(R.string.dl_notif_falha)
            terminados.any { it == EstadoDownload.PRONTO } -> getString(R.string.dl_notif_fim)
            else -> return // só pausou/cancelou: sem aviso
        }
        val abrir = PendingIntent.getActivity(
            this, 2, Intent(this, DownloadCentralActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(if (falha) android.R.drawable.stat_notify_error else R.drawable.ic_check)
            .setContentTitle(getString(R.string.dl_notif_titulo))
            .setContentText(texto)
            .setContentIntent(abrir)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID_FIM, n)
    }

    private fun criarCanal() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.dl_notif_canal), NotificationManager.IMPORTANCE_LOW)
                .apply { setShowBadge(false) }
        )
    }
}
