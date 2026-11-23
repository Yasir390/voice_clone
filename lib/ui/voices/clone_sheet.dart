import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../core/controller.dart';
import '../../core/native.dart';
import '../../theme/app_theme.dart';
import '../../widgets/common.dart';

Future<void> showCloneSheet(BuildContext context) {
  return showModalBottomSheet<void>(
    context: context,
    isScrollControlled: true,
    useSafeArea: true,
    isDismissible: false,
    builder: (_) => const _CloneSheet(),
  );
}

enum _Step { intro, recording, review, saving }

class _CloneSheet extends StatefulWidget {
  const _CloneSheet();

  @override
  State<_CloneSheet> createState() => _CloneSheetState();
}

class _CloneSheetState extends State<_CloneSheet> {
  _Step _step = _Step.intro;
  bool _consent = false;
  int _sampleMs = 0;
  String? _error;
  final _name = TextEditingController(text: 'My voice');
  StreamSubscription<void>? _autoStop;

  // ~15–20 s when read naturally: varied vowels and consonants help the model capture the voice.
  static const _script =
      'Hello! This is my own voice, recorded for Voxly. I love long walks on sunny afternoons, '
      'a good cup of coffee, and stories that make me laugh out loud. The quick brown fox jumps '
      'over the lazy dog, while the rain falls softly on the quiet city streets.';

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    _autoStop ??= VoxlyScope.read(context).recAutoStop.listen((_) => _stopRecording());
  }

  @override
  void dispose() {
    _autoStop?.cancel();
    _name.dispose();
    if (_step == _Step.recording) VoxlyNative.cancelRecording();
    super.dispose();
  }

  Future<void> _record() async {
    setState(() => _error = null);
    try {
      await VoxlyNative.startRecording();
      HapticFeedback.mediumImpact();
      setState(() => _step = _Step.recording);
    } on PlatformException catch (e) {
      setState(() => _error = e.message ?? 'Microphone unavailable');
    }
  }

  Future<void> _stopRecording() async {
    if (_step != _Step.recording) return;
    HapticFeedback.mediumImpact();
    final ms = await VoxlyNative.stopRecording();
    _toReview(ms);
  }

  Future<void> _import() async {
    setState(() => _error = null);
    try {
      final ms = await VoxlyNative.pickVoiceFile();
      if (ms != null) _toReview(ms);
    } on PlatformException catch (e) {
      setState(() => _error = e.message ?? 'Couldn\'t read that file');
    }
  }

  void _toReview(int? ms) {
    if (!mounted) return;
    if (ms == null || ms < 4000) {
      setState(() {
        _step = _Step.intro;
        _error = 'We need at least 4 seconds of clear speech (10–15 s is best). Please try again.';
      });
      return;
    }
    setState(() {
      _sampleMs = ms;
      _step = _Step.review;
    });
  }

  Future<void> _save() async {
    setState(() => _step = _Step.saving);
    final c = VoxlyScope.read(context);
    try {
      final v = await VoxlyNative.saveVoice(_name.text);
      await c.refreshVoices();
      await c.setDefaultVoice(v.id);
      if (!mounted) return;
      Navigator.pop(context);
      showToast(context, '"${v.name}" is ready and set as your voice');
    } on PlatformException catch (e) {
      setState(() {
        _step = _Step.review;
        _error = e.message;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final viewInsets = MediaQuery.viewInsetsOf(context).bottom;
    return Padding(
      padding: EdgeInsets.fromLTRB(24, 0, 24, 24 + viewInsets),
      child: AnimatedSize(
        duration: const Duration(milliseconds: 280),
        curve: Curves.easeOutCubic,
        child: AnimatedSwitcher(
          duration: const Duration(milliseconds: 250),
          child: KeyedSubtree(
            key: ValueKey(_step),
            child: switch (_step) {
              _Step.intro => _intro(),
              _Step.recording => _recording(),
              _Step.review || _Step.saving => _review(),
            },
          ),
        ),
      ),
    );
  }

  Widget _header(String title, String subtitle) => Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(children: [
            Expanded(child: Text(title, style: context.tt.headlineSmall)),
            IconButton(
              onPressed: () {
                if (_step == _Step.recording) VoxlyNative.cancelRecording();
                VoxlyNative.discardSample();
                Navigator.pop(context);
              },
              icon: const Icon(Icons.close_rounded),
            ),
          ]),
          const SizedBox(height: 4),
          Text(subtitle, style: context.tt.bodyMedium?.copyWith(color: context.vx.muted)),
          const SizedBox(height: 20),
        ],
      );

  Widget _errorBox() => _error == null
      ? const SizedBox.shrink()
      : Padding(
          padding: const EdgeInsets.only(bottom: 16),
          child: Row(children: [
            const Icon(Icons.error_outline_rounded, color: Color(0xFFFF5C7A), size: 18),
            const SizedBox(width: 8),
            Expanded(child: Text(_error!, style: context.tt.bodySmall?.copyWith(color: const Color(0xFFFF5C7A)))),
          ]),
        );

  Widget _intro() {
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        _header('Clone a voice', '15 seconds of clear speech gives the best result.'),
        _tip(Icons.volume_off_rounded, 'Find a quiet room with no music, fan or echo.'),
        _tip(Icons.record_voice_over_rounded, 'Hold the phone about 20 cm away and speak naturally.'),
        _tip(Icons.timer_rounded, 'Read for 15–20 seconds for the closest match.'),
        _tip(Icons.shield_rounded, 'Your recording never leaves this phone.'),
        const SizedBox(height: 12),
        VxCard(
          padding: const EdgeInsets.fromLTRB(8, 4, 16, 4),
          radius: VX.radiusSm,
          onTap: () => setState(() => _consent = !_consent),
          child: Row(children: [
            Checkbox(value: _consent, onChanged: (v) => setState(() => _consent = v ?? false)),
            Expanded(
              child: Text(
                'This is my voice, or I have the speaker\'s permission to clone it. I won\'t use it to impersonate or deceive anyone.',
                style: context.tt.bodySmall?.copyWith(color: context.cs.onSurface),
              ),
            ),
          ]),
        ),
        const SizedBox(height: 20),
        _errorBox(),
        GradientButton(label: 'Record my voice', icon: Icons.mic_rounded, onPressed: _consent ? _record : null),
        const SizedBox(height: 10),
        SizedBox(
          width: double.infinity,
          height: 52,
          child: TextButton.icon(
            onPressed: _consent ? _import : null,
            icon: const Icon(Icons.upload_file_rounded),
            label: const Text('Import an audio file'),
          ),
        ),
      ],
    );
  }

  Widget _tip(IconData icon, String text) => Padding(
        padding: const EdgeInsets.only(bottom: 12),
        child: Row(children: [
          Container(
            width: 34,
            height: 34,
            decoration: BoxDecoration(color: context.vx.subtle, borderRadius: BorderRadius.circular(10)),
            child: Icon(icon, size: 18, color: context.cs.primary),
          ),
          const SizedBox(width: 12),
          Expanded(child: Text(text, style: context.tt.bodyMedium)),
        ]),
      );

  Widget _recording() {
    final c = VoxlyScope.read(context);
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        _header('Listening…', 'Read this aloud in your natural voice:'),
        VxCard(
          radius: VX.radiusSm,
          child: Text('“$_script”', style: context.tt.titleMedium?.copyWith(height: 1.5, fontWeight: FontWeight.w600)),
        ),
        const SizedBox(height: 28),
        Center(
          child: ValueListenableBuilder<(double, int)>(
            valueListenable: c.recLevel,
            builder: (context, v, _) {
              final (level, ms) = v;
              final canStop = ms >= 5000;
              return Column(children: [
                GestureDetector(
                  onTap: canStop ? _stopRecording : null,
                  child: SizedBox(
                    width: 150,
                    height: 150,
                    child: Stack(alignment: Alignment.center, children: [
                      AnimatedContainer(
                        duration: const Duration(milliseconds: 90),
                        width: 96 + 54 * level,
                        height: 96 + 54 * level,
                        decoration: BoxDecoration(shape: BoxShape.circle, color: VX.pink.withValues(alpha: 0.18)),
                      ),
                      SizedBox(
                        width: 112,
                        height: 112,
                        child: CircularProgressIndicator(
                          value: (ms / 30000).clamp(0.0, 1.0),
                          strokeWidth: 4,
                          backgroundColor: context.vx.subtle,
                          strokeCap: StrokeCap.round,
                        ),
                      ),
                      Container(
                        width: 92,
                        height: 92,
                        decoration: const BoxDecoration(shape: BoxShape.circle, gradient: VX.brand),
                        child: Icon(canStop ? Icons.stop_rounded : Icons.mic_rounded, color: Colors.white, size: 40),
                      ),
                    ]),
                  ),
                ),
                const SizedBox(height: 12),
                Text(formatDuration(ms), style: context.tt.headlineSmall?.copyWith(fontFeatures: const [FontFeature.tabularFigures()])),
                const SizedBox(height: 4),
                Text(
                  ms < 5000
                      ? 'Keep reading…'
                      : ms < 14000
                          ? 'Good — keep going, 15 seconds gives the closest match'
                          : 'Excellent! Finish the sentence, then tap to stop',
                  style: context.tt.bodySmall,
                ),
              ]);
            },
          ),
        ),
        const SizedBox(height: 12),
      ],
    );
  }

  Widget _review() {
    final saving = _step == _Step.saving;
    return Column(
      mainAxisSize: MainAxisSize.min,
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        _header(
          'Sounds good?',
          'We kept ${(_sampleMs / 1000).toStringAsFixed(1)} s of clear speech for cloning'
              '${_sampleMs < 9000 ? '. Tip: 10–15 s of speech gives a much closer match — consider a retake.' : '.'}',
        ),
        VxCard(
          radius: VX.radiusSm,
          padding: const EdgeInsets.all(14),
          child: Row(children: [
            RoundIconButton(icon: Icons.play_arrow_rounded, filled: true, onPressed: VoxlyNative.playPendingSample),
            const SizedBox(width: 14),
            Expanded(child: Text('Play your sample', style: context.tt.titleSmall)),
            TextButton(
              onPressed: saving
                  ? null
                  : () {
                      VoxlyNative.discardSample();
                      setState(() => _step = _Step.intro);
                    },
              child: const Text('Retake'),
            ),
          ]),
        ),
        const SizedBox(height: 16),
        TextField(
          controller: _name,
          maxLength: 40,
          textCapitalization: TextCapitalization.words,
          decoration: const InputDecoration(labelText: 'Voice name', counterText: ''),
        ),
        const SizedBox(height: 20),
        _errorBox(),
        GradientButton(
          label: saving ? 'Matching your tone…' : 'Create voice',
          icon: Icons.auto_awesome_rounded,
          busy: saving,
          onPressed: saving ? null : _save,
        ),
        if (saving) ...[
          const SizedBox(height: 10),
          Text(
            'Voxly is speaking a test sentence in your voice and tuning it to sound like your recording. '
            'This takes a few seconds.',
            style: context.tt.bodySmall,
            textAlign: TextAlign.center,
          ),
        ],
      ],
    );
  }
}
