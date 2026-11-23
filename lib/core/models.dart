import 'package:flutter/foundation.dart';

enum EngineStatus { idle, loading, ready, failed }

@immutable
class EngineState {
  const EngineState(this.status, {this.error, this.loadMs = 0});
  final EngineStatus status;
  final String? error;
  final int loadMs;

  bool get modelMissing => error == 'MODEL_MISSING';

  factory EngineState.fromMap(Map m) => EngineState(
        EngineStatus.values.firstWhere((e) => e.name == m['status'], orElse: () => EngineStatus.idle),
        error: m['error'] as String?,
        loadMs: (m['loadMs'] as num?)?.toInt() ?? 0,
      );
}

@immutable
class Voice {
  const Voice({
    required this.id,
    required this.name,
    required this.gender,
    required this.accent,
    required this.tagline,
    required this.builtin,
    this.createdAt = 0,
  });

  final String id;
  final String name;
  final String gender;
  final String accent;
  final String tagline;
  final bool builtin;
  final int createdAt;

  bool get isCustom => !builtin;

  factory Voice.fromMap(Map m) => Voice(
        id: m['id'] as String,
        name: m['name'] as String,
        gender: m['gender'] as String? ?? '',
        accent: m['accent'] as String? ?? '',
        tagline: m['tagline'] as String? ?? '',
        builtin: m['builtin'] as bool? ?? true,
        createdAt: (m['createdAt'] as num?)?.toInt() ?? 0,
      );
}

@immutable
class Clip {
  const Clip({
    required this.id,
    required this.text,
    required this.voiceId,
    required this.voiceName,
    required this.createdAt,
    required this.durationMs,
    this.favorite = false,
  });

  final String id;
  final String text;
  final String voiceId;
  final String voiceName;
  final int createdAt;
  final int durationMs;
  final bool favorite;

  Clip copyWith({bool? favorite}) => Clip(
        id: id,
        text: text,
        voiceId: voiceId,
        voiceName: voiceName,
        createdAt: createdAt,
        durationMs: durationMs,
        favorite: favorite ?? this.favorite,
      );

  factory Clip.fromMap(Map m) => Clip(
        id: m['id'] as String,
        text: m['text'] as String,
        voiceId: m['voiceId'] as String,
        voiceName: m['voiceName'] as String,
        createdAt: (m['createdAt'] as num).toInt(),
        durationMs: (m['durationMs'] as num).toInt(),
        favorite: m['favorite'] as bool? ?? false,
      );
}

@immutable
class Settings {
  const Settings({
    this.defaultVoice = 'builtin:alba',
    this.quality = 1,
    this.temperature = 0.7,
    this.speed = 1.0,
    this.threads = 0,
    this.themeMode = 'system',
    this.onboarded = false,
  });

  final String defaultVoice;
  final int quality;
  final double temperature;
  final double speed;
  final int threads;
  final String themeMode;
  final bool onboarded;

  factory Settings.fromMap(Map m) => Settings(
        defaultVoice: m['defaultVoice'] as String? ?? 'builtin:alba',
        quality: (m['quality'] as num?)?.toInt() ?? 1,
        temperature: (m['temperature'] as num?)?.toDouble() ?? 0.7,
        speed: (m['speed'] as num?)?.toDouble() ?? 1.0,
        threads: (m['threads'] as num?)?.toInt() ?? 0,
        themeMode: m['themeMode'] as String? ?? 'system',
        onboarded: m['onboarded'] as bool? ?? false,
      );
}

/// Phase of the current speak / preview job.
enum JobPhase { none, generating, playing, paused, done, stopped, error }

@immutable
class JobState {
  const JobState({this.id, this.phase = JobPhase.none, this.error, this.firstAudioMs = -1, this.audioMs = 0, this.genMs = 0});
  final String? id;
  final JobPhase phase;
  final String? error;
  final int firstAudioMs;
  final int audioMs;
  final int genMs;

  bool get isActive => phase == JobPhase.generating || phase == JobPhase.playing || phase == JobPhase.paused;
  bool get isPreview => id != null && (id!.startsWith('preview:') || id == 'sample');
  String? get previewVoiceId => id != null && id!.startsWith('preview:') ? id!.substring(8) : null;

  /// Real-time factor: seconds of audio produced per second of compute.
  double get speedFactor => genMs > 0 ? audioMs / genMs : 0;
}

/// High-frequency (30 Hz) playback telemetry. Delivered through a ValueNotifier so
/// only the widgets that paint it repaint — never the whole tree.
@immutable
class Tick {
  const Tick({
    this.id,
    this.playedMs = 0,
    this.generatedMs = 0,
    this.generating = false,
    this.buffering = false,
    this.paused = false,
    this.level = 0,
  });
  final String? id;
  final int playedMs;
  final int generatedMs;
  final bool generating;
  final bool buffering;
  final bool paused;
  final double level;

  static const empty = Tick();
}

@immutable
class ClipPlayback {
  const ClipPlayback({this.id, this.state = 'stopped', this.positionMs = 0, this.durationMs = 0});
  final String? id;
  final String state;
  final int positionMs;
  final int durationMs;

  bool get isPlaying => state == 'playing';
  double get progress => durationMs > 0 ? (positionMs / durationMs).clamp(0.0, 1.0) : 0;

  static const none = ClipPlayback();
}
