package de.faserf.cinema.engine.mpv

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.UiModeManager
import android.content.Context
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioProfile
import android.media.AudioTrack
import android.os.Build
import android.provider.Settings
import android.util.Log

private const val TAG = "MpvSpdifProbe"

/**
 * Queries Android's audio policy to determine which compressed codecs (`ac3`, `eac3`, `truehd`, `dts`, `dts-hd`)
 * the active route carries undecoded for mpv's `audio-spdif`.
 */
fun supportedPassthroughCodecs(context: Context): List<String> {
    val encodings = try {
        advertisedEncodings(context)
    } catch (error: Exception) {
        Log.w(TAG, "Audio route capabilities unavailable; decoding instead of bitstreaming", error)
        return emptyList()
    }
    val shapeProbed = HashMap<MpvIecShape, Boolean>(3)
    val rawProbed = HashMap<Int, Boolean>(3)
    val sinkDecodesDts by lazy { hdmiSinkDecodesDts(context) }
    val codecs = mpvSpdifCodecs(
        supportsEncoding = { it in encodings },
        supportsShape = { shape -> shapeProbed.getOrPut(shape) { routeTakesIecShape(context, shape) } },
        supportsRawTrack = { encoding -> rawProbed.getOrPut(encoding) { supportsMpvRawTrack(context, encoding) } },
        sinkDecodes = { encoding -> !isDtsEncoding(encoding) || sinkDecodesDts },
    )
    if (codecs.isEmpty()) {
        Log.i(TAG, "Route takes no passthrough track; mpv will decode")
    } else {
        Log.i(TAG, "mpv will bitstream: $codecs")
    }
    return codecs.split(',').filter(String::isNotEmpty)
}

@SuppressLint("UnprotectedReceiver", "NewApi")
private fun advertisedEncodings(context: Context): Set<Int> {
    val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val resolver = context.contentResolver
    val tv = (context.applicationContext.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)
        ?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    return routePassthroughEncodings(
        sdkInt = Build.VERSION.SDK_INT,
        tvOrAutomotive = tv || context.packageManager.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE),
        manufacturerSetsExternalSurround = Build.MANUFACTURER == "Amazon" || Build.MANUFACTURER == "Xiaomi",
        directProfileEncodings = {
            manager.getDirectProfilesForAttributes(movieAudioAttributes())
                .filter { it.encapsulationType != AudioProfile.AUDIO_ENCAPSULATION_TYPE_IEC61937 }
                .map { it.format }
                .toSet()
        },
        bluetoothRoute = { routesToBluetooth(manager) },
        directPlaybackSupported = { encoding ->
            directPlaybackSupported(directProbeFormat(encoding, MPV_IEC_SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO))
        },
        externalSurroundForced = { Settings.Global.getInt(resolver, "use_external_surround_sound_flag", 0) == 1 },
        externalSurroundEnabled = { Settings.Global.getInt(resolver, "external_surround_sound_enabled", 0) == 1 },
        hdmiPlugEncodings = {
            context.registerReceiver(null, IntentFilter(AudioManager.ACTION_HDMI_AUDIO_PLUG))
                ?.takeIf { it.getIntExtra(AudioManager.EXTRA_AUDIO_PLUG_STATE, 0) == 1 }
                ?.let { it.getIntArrayExtra(AudioManager.EXTRA_ENCODINGS) ?: IntArray(0) }
        },
    )
}

private fun routesToBluetooth(manager: AudioManager): Boolean {
    val routed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        manager.getAudioDevicesForAttributes(movieAudioAttributes()).firstOrNull()
    } else {
        null
    }
    val devices = routed?.let { listOf(it) } ?: manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).asList()
    return devices.any { isBluetoothOutputType(it.type) }
}

private fun isBluetoothOutputType(type: Int): Boolean =
    type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
        type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            (type == AudioDeviceInfo.TYPE_BLE_HEADSET || type == AudioDeviceInfo.TYPE_BLE_SPEAKER)) ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && type == AudioDeviceInfo.TYPE_BLE_BROADCAST)

private fun routeTakesIecShape(context: Context, shape: MpvIecShape): Boolean = when (shape) {
    MpvIecShape.STEREO_48K -> iecShapeSupported(context, MPV_IEC_SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, MPV_IEC_CHANNEL_COUNT)
    MpvIecShape.STEREO_192K -> iecShapeSupported(context, MPV_IEC_HIGH_SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, MPV_IEC_CHANNEL_COUNT)
    MpvIecShape.SURROUND_192K -> iecShapeSupported(context, IEC_CARRIER_SAMPLE_RATE, AudioFormat.CHANNEL_OUT_7POINT1_SURROUND, IEC_CARRIER_CHANNEL_COUNT)
}

@SuppressLint("NewApi")
private fun iecShapeSupported(context: Context, sampleRate: Int, channelMask: Int, channelCount: Int): Boolean {
    val format = { directProbeFormat(AudioFormat.ENCODING_IEC61937, sampleRate, channelMask) }
    return iecRouteSupported(
        sdkInt = Build.VERSION.SDK_INT,
        canSizeBuffer = { canSizeDirectBuffer(sampleRate, channelMask, AudioFormat.ENCODING_IEC61937) },
        bitstreamSupported = { iecShapeDirectModeUsable(directPlaybackSupport(format())) },
        directPlaybackSupported = { directPlaybackSupported(format()) },
        hdmiRouteAdvertised = { hdmiAdvertisesIecRoute(context, sampleRate, channelCount) },
    )
}

@SuppressLint("NewApi")
private fun supportsMpvRawTrack(context: Context, encoding: Int): Boolean {
    val sampleRate = mpvRawSampleRate(encoding)
    val channelMask = mpvRawChannelMask(encoding)
    val format = { directProbeFormat(encoding, sampleRate, channelMask) }
    return iecRouteSupported(
        sdkInt = Build.VERSION.SDK_INT,
        canSizeBuffer = { canSizeDirectBuffer(sampleRate, channelMask, encoding) },
        bitstreamSupported = { rawTrackDirectModeUsable(directPlaybackSupport(format())) },
        directPlaybackSupported = { directPlaybackSupported(format()) },
        hdmiRouteAdvertised = { mpvRawTrackWithoutOracle(encoding) },
    )
}

private fun hdmiAdvertisesIecRoute(context: Context, sampleRate: Int, channelCount: Int): Boolean {
    val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    return manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { device ->
        isHdmiOutputType(device.type) &&
            AudioFormat.ENCODING_IEC61937 in device.encodings &&
            (device.sampleRates.isEmpty() || sampleRate in device.sampleRates) &&
            (device.channelCounts.isEmpty() || channelCount in device.channelCounts)
    }
}

private fun isHdmiOutputType(type: Int): Boolean =
    type == AudioDeviceInfo.TYPE_HDMI ||
        type == AudioDeviceInfo.TYPE_HDMI_ARC ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_HDMI_EARC)

private fun hdmiSinkDecodesDts(context: Context): Boolean = try {
    val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val outputs = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { device ->
        val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) device.address else ""
        AudioOutputRef(device.type, address, device.encodings)
    }
    val activeRoute = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        manager.getAudioDevicesForAttributes(movieAudioAttributes()).map { AudioOutputRef(it.type, it.address) }
    } else {
        null
    }
    sinkAdvertisesDts(movieSinkEncodings(outputs, activeRoute, ::isHdmiOutputType))
} catch (error: Exception) {
    Log.w(TAG, "HDMI sink inspection failed; keeping DTS decision to route probes", error)
    true
}

private fun canSizeDirectBuffer(sampleRate: Int, channelMask: Int, encoding: Int): Boolean = try {
    AudioTrack.getMinBufferSize(sampleRate, channelMask, encoding) > 0
} catch (_: Exception) {
    false
}

private fun movieAudioAttributes(): AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
    .build()

private fun directProbeFormat(encoding: Int, sampleRate: Int, channelMask: Int): AudioFormat =
    AudioFormat.Builder()
        .setEncoding(encoding)
        .setSampleRate(sampleRate)
        .setChannelMask(channelMask)
        .build()

@TargetApi(Build.VERSION_CODES.TIRAMISU)
private fun directPlaybackSupport(format: AudioFormat): Int =
    AudioManager.getDirectPlaybackSupport(format, movieAudioAttributes())

@TargetApi(Build.VERSION_CODES.Q)
private fun directPlaybackSupported(format: AudioFormat): Boolean =
    AudioTrack.isDirectPlaybackSupported(format, movieAudioAttributes())
