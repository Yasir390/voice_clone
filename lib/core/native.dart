import 'package:flutter/services.dart';

import 'models.dart';

/// Thin typed wrapper over the Kotlin bridge (`VoxlyBridge.kt`).
/// Only commands and small state maps cross the channel — never audio.
class VoxlyNative {
  static const _m = MethodChannel('app.voxly/engine');
  static const _e = EventChannel('app.voxly/events');

  static Stream<Map>? _events;
  static Stream<Map> get events => _events ??= _e.receiveBroadcastStream().map((e) => e as Map);

  static Future<Map> getState() async => (await _m.invokeMethod<Map>('getState'))!;
  static Future<void> loadEngine() => _m.invokeMethod('loadEngine');
  static Future<void> keepAlive() => _m.invokeMethod('keepAlive');

  static Future<Settings> updateSettings(Map<String, Object> values) async =>
      Settings.fromMap((await _m.invokeMethod<Map>('updateSettings', values))!);

  // Voices
  static Future<List<Voice>> getVoices() async =>
      ((await _m.invokeListMethod<Map>('getVoices')) ?? const []).map(Voice.fromMap).toList();
  static Future<void> previewVoice(String id) => _m.invokeMethod('previewVoice', {'voiceId': id});
  static Future<void> deleteVoice(String id) => _m.invokeMethod('deleteVoice', {'id': id});
  static Future<void> renameVoice(String id, String name) => _m.invokeMethod('renameVoice', {'id': id, 'name': name});

  // Cloning
  static Future<bool> startRecording() async => (await _m.invokeMethod<bool>('startRecording')) ?? false;
  /// Returns milliseconds of clear speech kept for cloning.
  static Future<int?> stopRecording() async =>
      ((await _m.invokeMethod<Map>('stopRecording'))?['speechMs'] as num?)?.toInt();
  static Future<void> cancelRecording() => _m.invokeMethod('cancelRecording');
  /// Returns milliseconds of clear speech kept for cloning.
  static Future<int?> pickVoiceFile() async =>
      ((await _m.invokeMethod<Map>('pickVoiceFile'))?['speechMs'] as num?)?.toInt();
  static Future<void> playPendingSample() => _m.invokeMethod('playPendingSample');
  static Future<void> discardSample() => _m.invokeMethod('discardSample');
  static Future<Voice> saveVoice(String name) async =>
      Voice.fromMap((await _m.invokeMethod<Map>('saveVoice', {'name': name}))!);

  // Speech
  static Future<String?> speak(String text, {required String voiceId, required double speed, bool save = true}) =>
      _m.invokeMethod<String>('speak', {'text': text, 'voiceId': voiceId, 'speed': speed, 'save': save});
  static Future<void> pause() => _m.invokeMethod('pause');
  static Future<void> resume() => _m.invokeMethod('resume');
  static Future<void> stop() => _m.invokeMethod('stop');
  static Future<void> setSpeed(double speed) => _m.invokeMethod('setSpeed', {'speed': speed});

  // Library
  static Future<List<Clip>> getClips() async =>
      ((await _m.invokeListMethod<Map>('getClips')) ?? const []).map(Clip.fromMap).toList();
  static Future<void> deleteClip(String id) => _m.invokeMethod('deleteClip', {'id': id});
  static Future<void> favoriteClip(String id, bool fav) => _m.invokeMethod('favoriteClip', {'id': id, 'favorite': fav});
  static Future<void> clearClips() => _m.invokeMethod('clearClips');
  static Future<void> playClip(String id, double speed) => _m.invokeMethod('playClip', {'id': id, 'speed': speed});
  static Future<void> toggleClip() => _m.invokeMethod('toggleClip');
  static Future<void> seekClip(int ms) => _m.invokeMethod('seekClip', {'ms': ms});
  static Future<void> stopClip() => _m.invokeMethod('stopClip');
  static Future<void> shareClip(String id) => _m.invokeMethod('shareClip', {'id': id});
  static Future<bool> exportClip(String id) async => (await _m.invokeMethod<bool>('exportClip', {'id': id})) ?? false;

  // System
  static Future<String?> consumeSharedText() => _m.invokeMethod<String>('consumeSharedText');
  static Future<bool> openTtsSettings() async => (await _m.invokeMethod<bool>('openTtsSettings')) ?? false;
  static Future<bool> isDefaultTts() async => (await _m.invokeMethod<bool>('isDefaultTts')) ?? false;
}
