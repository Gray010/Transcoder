package com.transcoder.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.IBinder
import android.provider.MediaStore
import com.antonkarpenko.ffmpegkit.FFmpegKit
import com.antonkarpenko.ffmpegkit.FFmpegKitConfig
import com.antonkarpenko.ffmpegkit.FFmpegSession
import com.antonkarpenko.ffmpegkit.FFprobeKit
import com.antonkarpenko.ffmpegkit.ReturnCode
import com.transcoder.core.NoAudioStream
import com.transcoder.core.NoVideoStream
import com.transcoder.core.OutputCollection
import com.transcoder.core.ProbeFailed
import com.transcoder.core.buildPlan
import com.transcoder.core.parseProbe
import com.transcoder.core.progressFraction
import com.transcoder.core.remainingMs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

private const val CHANNEL = "conversion"
private const val NOTIFICATION_ID = 1

/** Runs the jobs in [JobQueue] one at a time. */
class ConversionService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main)
    private var working = false
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val name = JobQueue.jobs.value.firstOrNull {
            it.state is JobState.Running || it.state == JobState.Probing || it.state == JobState.Queued
        }?.name ?: getString(R.string.app_name)
        // Required after every startForegroundService call, even while already working.
        startForeground(NOTIFICATION_ID, notification(name, null), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (!working) {
            working = true
            // The loop checks for work on the main thread, so it cannot miss a job added while stopping.
            scope.launch {
                while (true) {
                    val job = JobQueue.jobs.value.firstOrNull { it.state == JobState.Queued } ?: break
                    withContext(Dispatchers.IO) { convert(job) }
                }
                working = false
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(lastStartId)
            }
        }
        return START_NOT_STICKY
    }

    // Android 15 limits dataSync services to 6 hours a day and crashes the app if it keeps running.
    override fun onTimeout(startId: Int, fgsType: Int) {
        JobQueue.jobs.value.forEach { JobQueue.cancel(it.id) }
        stopSelf()
    }

    private suspend fun convert(job: Job) {
        var output: Uri? = null
        var done = false
        try {
            JobQueue.setState(job.id, JobState.Probing)
            notify(job.name, null)
            val probe = parseProbe(
                FFprobeKit.executeWithArguments(
                    arrayOf(
                        "-v", "quiet", "-print_format", "json", "-show_streams", "-show_format",
                        FFmpegKitConfig.getSafParameterForRead(this, job.source),
                    ),
                ).output,
            )
            if (JobQueue.isCancelled(job.id)) return
            JobQueue.setState(job.id, JobState.Running(progressFraction(0, probe.durationMs), null), probe.durationMs)

            // A saf: URL is forgotten once closed, so the input needs a new one after probing.
            val input = FFmpegKitConfig.getSafParameterForRead(this, job.source)
            // Planned before the insert so an unsuitable file never creates an entry; the output is filled in below.
            val plan = buildPlan(input, "", probe, job.format)
            val uri = insertOutput(job)
            output = uri
            val args = plan.args.dropLast(1) + FFmpegKitConfig.getSafParameter(this, uri, "rw")

            val session = execute(job, args.toTypedArray(), probe.durationMs)
            when {
                JobQueue.isCancelled(job.id) -> Unit
                ReturnCode.isSuccess(session.returnCode) -> {
                    contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    JobQueue.setState(job.id, JobState.Done(uri, plan.dropped))
                    done = !JobQueue.isCancelled(job.id)
                }
                else -> fail(job, R.string.err_failed, session.allLogsAsString)
            }
        } catch (e: Exception) {
            val message = when (e) {
                is NoVideoStream -> R.string.err_no_video
                is NoAudioStream -> R.string.err_no_audio
                is ProbeFailed -> R.string.err_unreadable
                else -> R.string.err_failed
            }
            fail(job, message, e.stackTraceToString())
        } finally {
            JobQueue.session = null
            // Only ever the entry inserted above, never the source.
            if (!done) output?.let { runCatching { contentResolver.delete(it, null, null) } }
        }
    }

    private fun fail(job: Job, message: Int, log: String) = JobQueue.setState(job.id, JobState.Failed(message, log))

    private fun insertOutput(job: Job): Uri {
        val format = job.format
        val (collection, directory) = when (format.collection) {
            OutputCollection.MOVIES -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to "Movies"
            OutputCollection.MUSIC -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to "Music"
            OutputCollection.PICTURES -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to "Pictures"
        }
        val base = job.name.substringBeforeLast('.').ifEmpty { job.name }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "$base.${format.ext}")
            put(MediaStore.MediaColumns.MIME_TYPE, format.mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$directory/Transcoder")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return checkNotNull(contentResolver.insert(collection, values)) { "MediaStore insert failed" }
    }

    /** Returns once FFmpeg has stopped, also after a cancel, so the output can be deleted safely. */
    private suspend fun execute(job: Job, args: Array<String>, durationMs: Long?): FFmpegSession {
        val start = System.currentTimeMillis()
        var lastPercent: Int? = null
        return suspendCancellableCoroutine { continuation ->
            val session = FFmpegKit.executeWithArgumentsAsync(
                args,
                { continuation.resume(it) },
                null,
                { statistics ->
                    // Repeats a cancel that arrived before FFmpeg had started.
                    if (JobQueue.isCancelled(job.id)) {
                        FFmpegKit.cancel(statistics.sessionId)
                    } else {
                        val fraction = progressFraction(statistics.time.toLong(), durationMs)
                        val left = remainingMs(fraction, System.currentTimeMillis() - start)
                        JobQueue.setState(job.id, JobState.Running(fraction, left))
                        val percent = fraction?.let { (it * 100).toInt() }
                        if (percent != lastPercent) {
                            lastPercent = percent
                            notify(job.name, percent)
                        }
                    }
                },
            )
            JobQueue.session = job.id to session.sessionId
            if (JobQueue.isCancelled(job.id)) FFmpegKit.cancel(session.sessionId)
        }
    }

    private fun notify(name: String, percent: Int?) =
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(name, percent))

    private fun notification(name: String, percent: Int?) = Notification.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_notify_sync)
        .setContentTitle(
            if (percent == null) getString(R.string.converting, name)
            else getString(R.string.converting_percent, name, percent),
        )
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .build()
}
