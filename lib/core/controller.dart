import 'dart:async';

import 'package:flutter/material.dart';

import 'models.dart';
import 'native.dart';

/// App-wide state. Low-frequency state lives here (ChangeNotifier); 30 Hz
/// playback telemetry goes through [tick] / [clipPlayback] so only the painters
/// listening to them rebuild.
class VoxlyController extends ChangeNotifier with WidgetsBindingObserver {
  VoxlyController() {
    WidgetsBinding.instance.addObserver(this);
  }

  EngineState engine = const EngineState(EngineStatus.idle);
  bool modelInstalled = true;
  int cores = 4;
  bool isDefaultTts = false;
  Settings settings = const Settings();
  List<Voice> voices = const [];
  List<Clip> clips = const [];
  JobState job = const JobState();
  bool ready = false;

  final tick = ValueNotifier<Tick>(Tick.empty);
  final clipPlayback = ValueNotifier<ClipPlayback>(ClipPlayback.none);
  final recLevel = ValueNotifier<(double, int)>((0, 0));
  final _sharedText = StreamController<String>.broadcast();
  final _recAutoStop = StreamController<void>.broadcast();
  final _messages = StreamController<String>.broadcast();

  /// Text shared into the app ("Share → Voxly" or "Read aloud").
  Stream<String> get sharedText => _sharedText.stream;
  Stream<void> get recAutoStop => _recAutoStop.stream;
  Stream<String> get messages => _messages.stream;

  StreamSubscription<Map>? _sub;
  Timer? _keepAlive;

  Future<void> init() async {
    _sub = VoxlyNative.events.listen(_onEvent);
    final s = await VoxlyNative.getState();
    engine = EngineState.fromMap(s['engine'] as Map);
    modelInstalled = s['modelInstalled'] as bool? ?? true;
    settings = Settings.fromMap(s['settings'] as Map);
    cores = (s['cores'] as num?)?.toInt() ?? 4;
    isDefaultTts = s['isDefaultTts'] as bool? ?? false;
    final results = await Future.wait([VoxlyNative.getVoices(), VoxlyNative.getClips()]);
    voices = results[0] as List<Voice>;
    clips = results[1] as List<Clip>;
    ready = true;
    notifyListeners();
    if (modelInstalled) unawaited(VoxlyNative.loadEngine());
    final shared = await VoxlyNative.consumeSharedText();
    if (shared != null) _sharedText.add(shared);
    _keepAlive = Timer.periodic(const Duration(minutes: 2), (_) => VoxlyNative.keepAlive());
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      VoxlyNative.isDefaultTts().then((v) {
        if (v != isDefaultTts) {
          isDefaultTts = v;
          notifyListeners();
        }
      });
      if (engine.status == EngineStatus.idle && modelInstalled) VoxlyNative.loadEngine();
    }
  }

  void _onEvent(Map e) {
    switch (e['type']) {
      case 'engine':
        engine = EngineState.fromMap(e);
        notifyListeners();
      case 'tick':
        tick.value = Tick(
          id: e['id'] as String?,
          playedMs: (e['playedMs'] as num).toInt(),
          generatedMs: (e['generatedMs'] as num).toInt(),
          generating: e['generating'] as bool,
          buffering: e['buffering'] as bool? ?? false,
          paused: e['paused'] as bool,
          level: (e['level'] as num).toDouble(),
        );
      case 'job':
        final phase = JobPhase.values.firstWhere((p) => p.name == e['state'], orElse: () => JobPhase.none);
        final id = e['id'] as String?;
        // Ignore late events from a job that has already been replaced.
        if (job.id != null && id != job.id && job.isActive && phase != JobPhase.generating && phase != JobPhase.playing) {
          return;
        }
        job = JobState(
          id: id,
          phase: phase,
          error: e['error'] as String?,
          firstAudioMs: (e['firstAudioMs'] as num?)?.toInt() ?? job.firstAudioMs,
          audioMs: (e['audioMs'] as num?)?.toInt() ?? 0,
          genMs: (e['genMs'] as num?)?.toInt() ?? 0,
        );
        if (phase == JobPhase.error) _messages.add(job.error ?? 'Something went wrong');
        if (!job.isActive) tick.value = Tick.empty;
        notifyListeners();
      case 'clipSaved':
        final clip = Clip.fromMap(e['clip'] as Map);
        clips = [clip, ...clips.where((c) => c.id != clip.id)];
        notifyListeners();
      case 'clip':
        final state = e['state'] as String;
        clipPlayback.value = (state == 'stopped' || state == 'completed' || state == 'error')
            ? ClipPlayback.none
            : ClipPlayback(
                id: e['id'] as String?,
                state: state,
                positionMs: (e['positionMs'] as num?)?.toInt() ?? 0,
                durationMs: (e['durationMs'] as num?)?.toInt() ?? 0,
              );
      case 'rec':
        recLevel.value = ((e['level'] as num).toDouble(), (e['elapsedMs'] as num).toInt());
      case 'recAutoStop':
        _recAutoStop.add(null);
      case 'voicesChanged':
        refreshVoices();
      case 'sharedText':
        _sharedText.add(e['text'] as String);
    }
  }

  // ------------------------------------------------------------------ voices

  Voice voiceById(String id) =>
      voices.firstWhere((v) => v.id == id, orElse: () => voices.isNotEmpty ? voices.first : _fallbackVoice);

  static const _fallbackVoice =
      Voice(id: 'builtin:alba', name: 'Alba', gender: 'female', accent: 'Natural', tagline: '', builtin: true);

  Voice get defaultVoice => voiceById(settings.defaultVoice);

  Future<void> setDefaultVoice(String id) => updateSettings({'defaultVoice': id});

  Future<void> previewVoice(String id) async {
    if (job.previewVoiceId == id && job.isActive) {
      await VoxlyNative.stop();
    } else {
      await VoxlyNative.previewVoice(id);
    }
  }

  Future<void> refreshVoices() async {
    voices = await VoxlyNative.getVoices();
    notifyListeners();
  }

  Future<void> deleteVoice(String id) async {
    await VoxlyNative.deleteVoice(id);
    voices = voices.where((v) => v.id != id).toList();
    if (settings.defaultVoice == id) {
      settings = Settings.fromMap({..._settingsMap(), 'defaultVoice': 'builtin:alba'});
    }
    notifyListeners();
  }

  Future<void> renameVoice(String id, String name) async {
    await VoxlyNative.renameVoice(id, name);
    await refreshVoices();
  }

  // ------------------------------------------------------------------ speech

  Future<void> speak(String text, {String? voiceId}) async {
    if (text.trim().isEmpty) return;
    final id = await VoxlyNative.speak(text, voiceId: voiceId ?? settings.defaultVoice, speed: settings.speed);
    job = JobState(id: id, phase: JobPhase.generating);
    notifyListeners();
  }

  Future<void> pause() => VoxlyNative.pause();
  Future<void> resume() => VoxlyNative.resume();
  Future<void> stop() => VoxlyNative.stop();

  Future<void> setSpeed(double speed) async {
    settings = Settings.fromMap({..._settingsMap(), 'speed': speed});
    notifyListeners();
    await VoxlyNative.setSpeed(speed);
    await VoxlyNative.updateSettings({'speed': speed});
  }

  // ----------------------------------------------------------------- library

  Future<void> playClip(String id) async {
    final cur = clipPlayback.value;
    if (cur.id == id) {
      await VoxlyNative.toggleClip();
    } else {
      await VoxlyNative.playClip(id, settings.speed);
    }
  }

  Future<void> deleteClip(String id) async {
    if (clipPlayback.value.id == id) await VoxlyNative.stopClip();
    await VoxlyNative.deleteClip(id);
    clips = clips.where((c) => c.id != id).toList();
    notifyListeners();
  }

  Future<void> toggleFavorite(Clip c) async {
    await VoxlyNative.favoriteClip(c.id, !c.favorite);
    clips = [for (final x in clips) x.id == c.id ? x.copyWith(favorite: !c.favorite) : x];
    notifyListeners();
  }

  Future<void> clearClips() async {
    await VoxlyNative.stopClip();
    await VoxlyNative.clearClips();
    clips = const [];
    notifyListeners();
  }

  // ---------------------------------------------------------------- settings

  Map<String, Object> _settingsMap() => {
        'defaultVoice': settings.defaultVoice,
        'quality': settings.quality,
        'temperature': settings.temperature,
        'speed': settings.speed,
        'threads': settings.threads,
        'themeMode': settings.themeMode,
        'onboarded': settings.onboarded,
      };

  Future<void> updateSettings(Map<String, Object> values) async {
    settings = Settings.fromMap({..._settingsMap(), ...values});
    notifyListeners();
    settings = await VoxlyNative.updateSettings(values);
    notifyListeners();
  }

  ThemeMode get themeMode => switch (settings.themeMode) {
        'light' => ThemeMode.light,
        'dark' => ThemeMode.dark,
        _ => ThemeMode.system,
      };

  void toast(String message) => _messages.add(message);

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _sub?.cancel();
    _keepAlive?.cancel();
    tick.dispose();
    clipPlayback.dispose();
    recLevel.dispose();
    super.dispose();
  }
}

/// Makes the controller available to the widget tree.
class VoxlyScope extends InheritedNotifier<VoxlyController> {
  const VoxlyScope({super.key, required VoxlyController controller, required super.child})
      : super(notifier: controller);

  /// Subscribes to changes.
  static VoxlyController of(BuildContext context) =>
      context.dependOnInheritedWidgetOfExactType<VoxlyScope>()!.notifier!;

  /// Reads without subscribing (for callbacks).
  static VoxlyController read(BuildContext context) =>
      context.getInheritedWidgetOfExactType<VoxlyScope>()!.notifier!;
}
