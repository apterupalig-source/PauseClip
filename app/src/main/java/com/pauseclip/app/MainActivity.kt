package com.pauseclip.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * PauseClip records audio clips (M4A/AAC) and lets the user pause and resume
 * mid-recording without splitting the clip. Saved clips live in the app's
 * private files directory and can be played back or deleted from the list.
 */
class MainActivity : Activity() {

    private enum class RecorderState { IDLE, RECORDING, PAUSED, PLAYING }

    private lateinit var timerText: TextView
    private lateinit var statusText: TextView
    private lateinit var recordButton: Button
    private lateinit var pauseButton: Button
    private lateinit var clipsList: ListView
    private lateinit var emptyText: TextView

    private lateinit var clipsDir: File
    private lateinit var adapter: ArrayAdapter<String>

    private val clips = mutableListOf<File>()
    private val handler = Handler(Looper.getMainLooper())

    private var recorder: MediaRecorder? = null
    private var player: MediaPlayer? = null
    private var playingFile: File? = null
    private var currentClip: File? = null

    private var state = RecorderState.IDLE
    private var elapsedBeforePauseMs = 0L
    private var segmentStartMs = 0L

    private val ticker = object : Runnable {
        override fun run() {
            updateTimer()
            if (state == RecorderState.RECORDING || state == RecorderState.PAUSED) {
                handler.postDelayed(this, 100L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        timerText = findViewById(R.id.timerText)
        statusText = findViewById(R.id.statusText)
        recordButton = findViewById(R.id.recordButton)
        pauseButton = findViewById(R.id.pauseButton)
        clipsList = findViewById(R.id.clipsList)
        emptyText = findViewById(R.id.emptyText)

        clipsDir = File(filesDir, "clips")
        if (!clipsDir.exists()) clipsDir.mkdirs()

        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf<String>())
        clipsList.adapter = adapter

        recordButton.setOnClickListener { onRecordClicked() }
        pauseButton.setOnClickListener { onPauseClicked() }

        clipsList.setOnItemClickListener { _, _, position, _ -> handleItemClick(position) }
        clipsList.setOnItemLongClickListener { _, _, position, _ ->
            clips.getOrNull(position)?.let { confirmDelete(it) }
            true
        }

        refreshClips()
        updateUi()
        updateTimer()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_RECORD_AUDIO) {
            val granted = grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                startRecording()
            } else {
                toast(getString(R.string.toast_permission_required))
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(ticker)
        stopPlayback()
        val rec = recorder
        recorder = null
        if (rec != null) {
            try {
                rec.stop()
            } catch (ignored: Exception) {
                // Recording was too short or already stopped.
            }
            try {
                rec.release()
            } catch (ignored: Exception) {
                // Nothing else to release.
            }
        }
        currentClip = null
    }

    private fun onRecordClicked() {
        when (state) {
            RecorderState.IDLE -> startRecording()
            RecorderState.RECORDING, RecorderState.PAUSED -> stopRecording()
            RecorderState.PLAYING -> {
                stopPlayback()
                updateUi()
            }
        }
    }

    private fun onPauseClicked() {
        when (state) {
            RecorderState.RECORDING -> {
                val rec = recorder ?: return
                try {
                    rec.pause()
                } catch (e: Exception) {
                    toast(getString(R.string.toast_pause_failed))
                    return
                }
                elapsedBeforePauseMs += SystemClock.elapsedRealtime() - segmentStartMs
                state = RecorderState.PAUSED
                updateUi()
            }
            RecorderState.PAUSED -> {
                val rec = recorder ?: return
                try {
                    rec.resume()
                } catch (e: Exception) {
                    toast(getString(R.string.toast_resume_failed))
                    return
                }
                segmentStartMs = SystemClock.elapsedRealtime()
                state = RecorderState.RECORDING
                updateUi()
            }
            else -> Unit
        }
    }

    @Suppress("DEPRECATION")
    private fun newRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            MediaRecorder()
        }

    private fun startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_RECORD_AUDIO)
            return
        }

        stopPlayback()

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(clipsDir, "clip_$stamp.m4a")

        var pending: MediaRecorder? = null
        try {
            val created = newRecorder()
            pending = created
            created.setAudioSource(MediaRecorder.AudioSource.MIC)
            created.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            created.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            created.setAudioEncodingBitRate(128_000)
            created.setAudioSamplingRate(44_100)
            created.setOutputFile(file.absolutePath)
            created.prepare()
            created.start()
            recorder = created
            currentClip = file
        } catch (e: Exception) {
            val failed = pending
            if (failed != null) {
                try {
                    failed.release()
                } catch (ignored: Exception) {
                    // Nothing else to release.
                }
            }
            recorder = null
            currentClip = null
            if (file.exists()) file.delete()
            toast(getString(R.string.toast_record_failed))
            updateUi()
            return
        }

        elapsedBeforePauseMs = 0L
        segmentStartMs = SystemClock.elapsedRealtime()
        state = RecorderState.RECORDING
        updateUi()
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    private fun stopRecording() {
        val rec = recorder
        recorder = null
        handler.removeCallbacks(ticker)

        if (state == RecorderState.RECORDING) {
            elapsedBeforePauseMs += SystemClock.elapsedRealtime() - segmentStartMs
        }

        val file = currentClip
        currentClip = null
        state = RecorderState.IDLE
        elapsedBeforePauseMs = 0L
        segmentStartMs = 0L

        var stopped = false
        if (rec != null) {
            try {
                rec.stop()
                stopped = true
            } catch (e: RuntimeException) {
                stopped = false
            }
            try {
                rec.release()
            } catch (ignored: Exception) {
                // Nothing else to release.
            }
        }

        if (stopped && file != null && file.exists() && file.length() > 0L) {
            refreshClips()
            toast(getString(R.string.toast_clip_saved))
        } else {
            if (file != null && file.exists()) file.delete()
            toast(getString(R.string.toast_clip_discarded))
        }

        timerText.text = getString(R.string.timer_zero)
        updateUi()
    }

    private fun handleItemClick(position: Int) {
        val file = clips.getOrNull(position) ?: return
        if (state == RecorderState.RECORDING || state == RecorderState.PAUSED) {
            toast(getString(R.string.toast_finish_recording_first))
            return
        }
        if (file == playingFile) {
            stopPlayback()
            updateUi()
        } else {
            startPlayback(file)
        }
    }

    private fun startPlayback(file: File) {
        stopPlayback()
        val mp = MediaPlayer()
        try {
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener {
                stopPlayback()
                updateUi()
            }
            mp.setOnErrorListener { _, _, _ ->
                stopPlayback()
                updateUi()
                true
            }
            mp.prepare()
            mp.start()
        } catch (e: Exception) {
            try {
                mp.release()
            } catch (ignored: Exception) {
                // Nothing else to release.
            }
            toast(getString(R.string.toast_playback_failed))
            updateUi()
            return
        }
        player = mp
        playingFile = file
        state = RecorderState.PLAYING
        updateUi()
    }

    private fun stopPlayback() {
        val mp = player
        player = null
        playingFile = null
        if (mp != null) {
            try {
                if (mp.isPlaying) mp.stop()
            } catch (ignored: Exception) {
                // Player was not in a stoppable state.
            }
            try {
                mp.release()
            } catch (ignored: Exception) {
                // Nothing else to release.
            }
        }
        if (state == RecorderState.PLAYING) state = RecorderState.IDLE
    }

    private fun confirmDelete(file: File) {
        if (state == RecorderState.RECORDING || state == RecorderState.PAUSED) {
            toast(getString(R.string.toast_finish_recording_first))
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.delete_title)
            .setMessage(R.string.delete_message)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                if (file == playingFile) stopPlayback()
                if (file.exists()) file.delete()
                refreshClips()
                updateUi()
                toast(getString(R.string.toast_clip_deleted))
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun refreshClips() {
        val files = clipsDir.listFiles { file -> file.isFile && file.name.endsWith(".m4a") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
        clips.clear()
        clips.addAll(files)
        adapter.clear()
        adapter.addAll(files.map { describe(it) })
        adapter.notifyDataSetChanged()
        emptyText.visibility = if (files.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun describe(file: File): String {
        val stampFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        val readableFormat = SimpleDateFormat("MMM d, HH:mm", Locale.US)
        val stamp = file.nameWithoutExtension.removePrefix("clip_")
        val dateText = try {
            val parsed = stampFormat.parse(stamp)
            readableFormat.format(parsed ?: Date(file.lastModified()))
        } catch (e: Exception) {
            readableFormat.format(Date(file.lastModified()))
        }
        val kb = (file.length() + 1023L) / 1024L
        return "${dateText}  -  ${kb} KB"
    }

    private fun updateTimer() {
        val ms = currentElapsedMs()
        val tenths = (ms / 100L) % 10L
        val totalSeconds = ms / 1000L
        val seconds = totalSeconds % 60L
        val minutes = (totalSeconds / 60L) % 60L
        val hours = totalSeconds / 3600L
        val text = if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d.%d", hours, minutes, seconds, tenths)
        } else {
            String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
        }
        timerText.text = text
    }

    private fun currentElapsedMs(): Long {
        return if (state == RecorderState.RECORDING) {
            elapsedBeforePauseMs + (SystemClock.elapsedRealtime() - segmentStartMs)
        } else {
            elapsedBeforePauseMs
        }
    }

    private fun updateUi() {
        when (state) {
            RecorderState.IDLE -> {
                recordButton.text = getString(R.string.action_record)
                recordButton.isEnabled = true
                pauseButton.text = getString(R.string.action_pause)
                pauseButton.isEnabled = false
                statusText.text = getString(R.string.status_idle)
            }
            RecorderState.RECORDING -> {
                recordButton.text = getString(R.string.action_stop_save)
                recordButton.isEnabled = true
                pauseButton.text = getString(R.string.action_pause)
                pauseButton.isEnabled = true
                statusText.text = getString(R.string.status_recording)
            }
            RecorderState.PAUSED -> {
                recordButton.text = getString(R.string.action_stop_save)
                recordButton.isEnabled = true
                pauseButton.text = getString(R.string.action_resume)
                pauseButton.isEnabled = true
                statusText.text = getString(R.string.status_paused)
            }
            RecorderState.PLAYING -> {
                recordButton.text = getString(R.string.action_record)
                recordButton.isEnabled = true
                pauseButton.text = getString(R.string.action_pause)
                pauseButton.isEnabled = false
                statusText.text = getString(R.string.status_playing)
            }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val REQUEST_RECORD_AUDIO = 42
    }
}
