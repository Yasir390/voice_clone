import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../core/controller.dart';
import '../../core/models.dart';
import '../../theme/app_theme.dart';
import '../../widgets/common.dart';
import '../../widgets/waveform.dart';
import '../voices/voice_picker.dart';

class StudioPage extends StatefulWidget {
  const StudioPage({super.key, required this.onOpenVoices});
  final VoidCallback onOpenVoices;

  @override
  State<StudioPage> createState() => StudioPageState();
}

class StudioPageState extends State<StudioPage> {
  final _text = TextEditingController();
  final _focus = FocusNode();
  final _scroll = ScrollController();

  static const _maxChars = 20000;

  static const _prompts = [
    ('Bedtime story', Icons.nightlight_round,
        'Once upon a time, in a village tucked between two quiet hills, there lived a little fox who collected starlight in a glass jar.'),
    ('Product intro', Icons.rocket_launch_rounded,
        'Meet Voxly: natural, expressive speech generated entirely on your phone. No internet, no waiting, and your words never leave your device.'),
    ('Motivation', Icons.bolt_rounded,
        'Small steps every day add up to big results. Start where you are, use what you have, and do what you can.'),
    ('Podcast intro', Icons.mic_rounded,
        'Hey everyone, and welcome back to the show! Today we are diving into a topic I have been excited about all week.'),
  ];

  @override
  void initState() {
    super.initState();
    _text.addListener(() => setState(() {}));
  }

  @override
  void dispose() {
    _text.dispose();
    _focus.dispose();
    _scroll.dispose();
    super.dispose();
  }

  /// Called when text is shared into the app.
  void receiveSharedText(String text) {
    _text.text = text;
    _text.selection = TextSelection.collapsed(offset: text.length);
    VoxlyScope.read(context).speak(text);
    _revealPlayer();
  }

  Future<void> _paste() async {
    final data = await Clipboard.getData(Clipboard.kTextPlain);
    final t = data?.text?.trim();
    if (t == null || t.isEmpty) return;
    _text.text = t.length > _maxChars ? t.substring(0, _maxChars) : t;
    _text.selection = TextSelection.collapsed(offset: _text.text.length);
  }

  void _speak() {
    _focus.unfocus();
    VoxlyScope.read(context).speak(_text.text);
    _revealPlayer();
  }

  /// Scrolls so the live player panel is visible once it animates in.
  void _revealPlayer() {
    Future.delayed(const Duration(milliseconds: 380), () {
      if (!mounted || !_scroll.hasClients) return;
      _scroll.animateTo(_scroll.position.maxScrollExtent,
          duration: const Duration(milliseconds: 450), curve: Curves.easeOutCubic);
    });
  }

  @override
  Widget build(BuildContext context) {
    final c = VoxlyScope.of(context);
    final job = c.job;
    final speakingMain = job.isActive && !job.isPreview;
    final canSpeak = _text.text.trim().isNotEmpty && c.engine.status != EngineStatus.failed;
    final bottomInset = MediaQuery.paddingOf(context).bottom;

    final compact = MediaQuery.sizeOf(context).height < 760;
    // Scaffold.extendBody already folds the floating nav bar into the bottom padding.
    final navClearance = bottomInset;

    return GestureDetector(
      onTap: () => _focus.unfocus(),
      behavior: HitTestBehavior.translucent,
      child: Stack(
        children: [
          CustomScrollView(
            controller: _scroll,
            keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag,
            slivers: [
              SliverSafeArea(
                bottom: false,
                sliver: SliverPadding(
                  padding: const EdgeInsets.fromLTRB(20, 12, 20, 0),
                  sliver: SliverList.list(children: [
                    _Header(engine: c.engine),
                    SizedBox(height: compact ? 14 : 22),
                    Text('What should\nI say today?', style: context.tt.headlineMedium?.copyWith(height: 1.15)),
                    SizedBox(height: compact ? 14 : 20),
                    _Editor(
                      controller: _text,
                      focus: _focus,
                      maxChars: _maxChars,
                      minLines: compact ? 4 : 6,
                      onPaste: _paste,
                      onClear: () => _text.clear(),
                    ),
                    AnimatedSize(
                      duration: const Duration(milliseconds: 250),
                      curve: Curves.easeOutCubic,
                      child: _text.text.isEmpty
                          ? Padding(
                              padding: const EdgeInsets.only(top: 14),
                              child: SizedBox(
                                height: 40,
                                child: ListView.separated(
                                  scrollDirection: Axis.horizontal,
                                  itemCount: _prompts.length,
                                  separatorBuilder: (_, _) => const SizedBox(width: 8),
                                  itemBuilder: (_, i) => ActionChip(
                                    avatar: Icon(_prompts[i].$2, size: 16, color: context.cs.primary),
                                    label: Text(_prompts[i].$1),
                                    onPressed: () => _text.text = _prompts[i].$3,
                                  ),
                                ),
                              ),
                            )
                          : const SizedBox(width: double.infinity),
                    ),
                    const SizedBox(height: 16),
                    _VoiceAndSpeed(onOpenVoices: widget.onOpenVoices),
                    const SizedBox(height: 16),
                    AnimatedSwitcher(
                      duration: const Duration(milliseconds: 350),
                      switchInCurve: Curves.easeOutCubic,
                      transitionBuilder: (child, a) => FadeTransition(
                        opacity: a,
                        child: SizeTransition(sizeFactor: a, alignment: Alignment.topCenter, child: child),
                      ),
                      child: speakingMain || (job.phase == JobPhase.done && !job.isPreview)
                          ? _PlayerPanel(key: const ValueKey('player'), job: job)
                          : const SizedBox(key: ValueKey('none'), width: double.infinity),
                    ),
                    const SizedBox(height: 12),
                    Center(
                      child: Row(mainAxisSize: MainAxisSize.min, children: [
                        Icon(Icons.lock_rounded, size: 13, color: context.vx.muted),
                        const SizedBox(width: 6),
                        Text('100% on-device · works offline', style: context.tt.bodySmall),
                      ]),
                    ),
                    // Room for the pinned action bar + floating nav bar.
                    SizedBox(height: navClearance + 92),
                  ]),
                ),
              ),
            ],
          ),
          // Primary action pinned just above the nav bar: always reachable on small screens.
          Positioned(
            left: 0,
            right: 0,
            bottom: navClearance,
            child: DecoratedBox(
              decoration: BoxDecoration(
                gradient: LinearGradient(
                  begin: Alignment.topCenter,
                  end: Alignment.bottomCenter,
                  colors: [context.vx.background.withValues(alpha: 0), context.vx.background.withValues(alpha: 0.92)],
                  stops: const [0, 0.45],
                ),
              ),
              child: Padding(
                padding: const EdgeInsets.fromLTRB(20, 18, 20, 10),
                child: speakingMain
                    ? _StopButton(onPressed: c.stop)
                    : GradientButton(
                        label: c.engine.status == EngineStatus.loading ? 'Warming up…' : 'Speak',
                        icon: Icons.play_arrow_rounded,
                        height: compact ? 54 : 60,
                        busy: c.engine.status == EngineStatus.loading && canSpeak,
                        onPressed: canSpeak ? _speak : null,
                      ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _Header extends StatelessWidget {
  const _Header({required this.engine});
  final EngineState engine;

  @override
  Widget build(BuildContext context) {
    final (label, color, icon) = switch (engine.status) {
      EngineStatus.ready => ('Ready', VX.mint, Icons.bolt_rounded),
      EngineStatus.loading => ('Loading voice engine', VX.amber, Icons.hourglass_top_rounded),
      EngineStatus.failed => ('Engine error', const Color(0xFFFF5C7A), Icons.error_outline_rounded),
      EngineStatus.idle => ('Sleeping · tap Speak', context.vx.muted, Icons.bedtime_rounded),
    };
    return Row(
      children: [
        Container(
          width: 36,
          height: 36,
          decoration: BoxDecoration(gradient: VX.brand, borderRadius: BorderRadius.circular(11)),
          child: const Icon(Icons.graphic_eq_rounded, color: Colors.white, size: 22),
        ),
        const SizedBox(width: 10),
        ShaderMask(
          shaderCallback: (r) => VX.brand.createShader(r),
          child: Text('Voxly', style: context.tt.titleLarge?.copyWith(color: Colors.white, fontWeight: FontWeight.w800)),
        ),
        const Spacer(),
        AnimatedSwitcher(
          duration: const Duration(milliseconds: 300),
          child: Pill(label, key: ValueKey(label), color: color, icon: icon),
        ),
      ],
    );
  }
}

class _Editor extends StatelessWidget {
  const _Editor({
    required this.controller,
    required this.focus,
    required this.maxChars,
    required this.minLines,
    required this.onPaste,
    required this.onClear,
  });
  final int minLines;
  final TextEditingController controller;
  final FocusNode focus;
  final int maxChars;
  final VoidCallback onPaste;
  final VoidCallback onClear;

  @override
  Widget build(BuildContext context) {
    final vx = context.vx;
    final len = controller.text.length;
    return ListenableBuilder(
      listenable: focus,
      builder: (context, _) => AnimatedContainer(
        duration: const Duration(milliseconds: 220),
        decoration: BoxDecoration(
          borderRadius: BorderRadius.circular(VX.radius),
          gradient: focus.hasFocus ? VX.brand : null,
          color: focus.hasFocus ? null : vx.cardBorder,
          boxShadow: focus.hasFocus ? [BoxShadow(color: vx.glow, blurRadius: 24)] : null,
        ),
        padding: const EdgeInsets.all(1.5),
        child: Container(
          decoration: BoxDecoration(color: vx.card, borderRadius: BorderRadius.circular(VX.radius - 1.5)),
          padding: const EdgeInsets.fromLTRB(18, 6, 10, 10),
          child: Column(
            children: [
              TextField(
                controller: controller,
                focusNode: focus,
                minLines: minLines,
                maxLines: 12,
                maxLength: maxChars,
                keyboardType: TextInputType.multiline,
                textCapitalization: TextCapitalization.sentences,
                style: context.tt.bodyLarge?.copyWith(fontSize: 17),
                decoration: InputDecoration(
                  hintText: 'Type or paste anything — an article, a story, a message…',
                  filled: false,
                  border: InputBorder.none,
                  counterText: '',
                  contentPadding: const EdgeInsets.only(top: 12, right: 8),
                  hintStyle: context.tt.bodyLarge?.copyWith(color: vx.muted, fontSize: 17),
                ),
              ),
              Row(
                children: [
                  Text(
                    len == 0 ? 'English' : '$len chars · ~${_estimate(len)}',
                    style: context.tt.labelMedium,
                  ),
                  const Spacer(),
                  if (len > 0)
                    RoundIconButton(icon: Icons.close_rounded, size: 38, tooltip: 'Clear', onPressed: onClear),
                  const SizedBox(width: 8),
                  RoundIconButton(icon: Icons.content_paste_rounded, size: 38, tooltip: 'Paste', onPressed: onPaste),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }

  /// ~15 characters per second of speech at normal pace.
  String _estimate(int chars) {
    final s = (chars / 15).round();
    return s < 60 ? '${s}s audio' : '${(s / 60).toStringAsFixed(s < 600 ? 1 : 0)} min audio';
  }
}

class _VoiceAndSpeed extends StatelessWidget {
  const _VoiceAndSpeed({required this.onOpenVoices});
  final VoidCallback onOpenVoices;

  @override
  Widget build(BuildContext context) {
    final c = VoxlyScope.of(context);
    final v = c.defaultVoice;
    return Row(
      children: [
        Expanded(
          child: VxCard(
            padding: const EdgeInsets.fromLTRB(12, 12, 14, 12),
            onTap: () => showVoicePicker(context),
            child: Row(
              children: [
                VoiceAvatar(voice: v, size: 44),
                const SizedBox(width: 12),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text('Voice', style: context.tt.labelMedium),
                      Text(v.name, style: context.tt.titleMedium, overflow: TextOverflow.ellipsis),
                    ],
                  ),
                ),
                Icon(Icons.unfold_more_rounded, color: context.vx.muted),
              ],
            ),
          ),
        ),
        const SizedBox(width: 12),
        VxCard(
          padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 12),
          onTap: () => _showSpeed(context),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text('Speed', style: context.tt.labelMedium),
              Text('${_fmt(c.settings.speed)}×', style: context.tt.titleMedium),
            ],
          ),
        ),
      ],
    );
  }

  static String _fmt(double s) => s.toStringAsFixed(s * 100 % 10 == 0 ? 1 : 2);

  void _showSpeed(BuildContext context) {
    showModalBottomSheet<void>(
      context: context,
      builder: (ctx) => const _SpeedSheet(),
    );
  }
}

class _SpeedSheet extends StatelessWidget {
  const _SpeedSheet();

  static const _presets = [0.75, 1.0, 1.25, 1.5, 2.0];

  @override
  Widget build(BuildContext context) {
    final c = VoxlyScope.of(context);
    final speed = c.settings.speed;
    return SafeArea(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(24, 0, 24, 24),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(children: [
              Text('Playback speed', style: context.tt.titleLarge),
              const Spacer(),
              Text('${_VoiceAndSpeed._fmt(speed)}×',
                  style: context.tt.titleLarge?.copyWith(color: context.cs.primary)),
            ]),
            const SizedBox(height: 4),
            Text('Pitch stays natural at any speed.', style: context.tt.bodySmall),
            const SizedBox(height: 12),
            Slider(
              value: speed,
              min: 0.5,
              max: 2.0,
              divisions: 30,
              onChanged: (v) => c.setSpeed(double.parse(v.toStringAsFixed(2))),
            ),
            const SizedBox(height: 8),
            Wrap(
              spacing: 8,
              children: [
                for (final p in _presets)
                  ChoiceChip(
                    label: Text('${_VoiceAndSpeed._fmt(p)}×'),
                    selected: (speed - p).abs() < 0.01,
                    onSelected: (_) => c.setSpeed(p),
                  ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _PlayerPanel extends StatelessWidget {
  const _PlayerPanel({super.key, required this.job});
  final JobState job;

  @override
  Widget build(BuildContext context) {
    final c = VoxlyScope.read(context);
    final done = job.phase == JobPhase.done;
    return VxCard(
      padding: const EdgeInsets.fromLTRB(20, 18, 20, 18),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          ValueListenableBuilder<Tick>(
            valueListenable: c.tick,
            builder: (context, t, _) {
              final status = switch (job.phase) {
                JobPhase.paused => 'Paused',
                JobPhase.done => 'Finished',
                _ when t.buffering && t.playedMs == 0 => 'Preparing audio…',
                _ when t.buffering => 'Catching up…',
                JobPhase.generating => 'Preparing audio…',
                _ => 'Speaking',
              };
              return Row(
                children: [
                  if (job.phase == JobPhase.playing) ...[
                    const EqualizerIcon(size: 16),
                    const SizedBox(width: 8),
                  ],
                  Expanded(child: Text(status, style: context.tt.titleSmall, overflow: TextOverflow.ellipsis)),
                  const SizedBox(width: 8),
                  if (!done)
                    Text(
                      '${formatDuration(t.playedMs)} / ${formatDuration(t.generatedMs)}${t.generating ? '+' : ''}',
                      style: context.tt.labelMedium?.copyWith(fontFeatures: const [FontFeature.tabularFigures()]),
                    ),
                ],
              );
            },
          ),
          const SizedBox(height: 12),
          LiveWaveform(tick: c.tick, active: !done, height: 84),
          const SizedBox(height: 12),
          if (done)
            _DoneStats(job: job)
          else
            Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                RoundIconButton(
                  icon: job.phase == JobPhase.paused ? Icons.play_arrow_rounded : Icons.pause_rounded,
                  size: 52,
                  filled: true,
                  tooltip: job.phase == JobPhase.paused ? 'Resume' : 'Pause',
                  onPressed: job.phase == JobPhase.generating
                      ? null
                      : (job.phase == JobPhase.paused ? c.resume : c.pause),
                ),
              ],
            ),
        ],
      ),
    );
  }
}

class _DoneStats extends StatelessWidget {
  const _DoneStats({required this.job});
  final JobState job;

  @override
  Widget build(BuildContext context) {
    final rtf = job.speedFactor;
    return Row(
      children: [
        const Icon(Icons.check_circle_rounded, color: VX.mint, size: 20),
        const SizedBox(width: 8),
        Expanded(
          child: Text(
            'Saved to Library · ${formatDuration(job.audioMs)}'
            '${rtf > 0 ? ' · ${rtf.toStringAsFixed(1)}× real-time' : ''}',
            style: context.tt.bodySmall?.copyWith(color: context.cs.onSurface),
          ),
        ),
        if (job.firstAudioMs > 0) Pill('${job.firstAudioMs} ms to first word', color: VX.cyan),
      ],
    );
  }
}

class _StopButton extends StatelessWidget {
  const _StopButton({required this.onPressed});
  final VoidCallback onPressed;

  @override
  Widget build(BuildContext context) {
    return SizedBox(
      height: 60,
      width: double.infinity,
      child: OutlinedButton.icon(
        style: OutlinedButton.styleFrom(
          shape: const StadiumBorder(),
          side: BorderSide(color: context.cs.primary, width: 1.5),
          textStyle: context.tt.titleMedium?.copyWith(fontWeight: FontWeight.w800),
        ),
        onPressed: () {
          HapticFeedback.mediumImpact();
          onPressed();
        },
        icon: const Icon(Icons.stop_rounded),
        label: const Text('Stop'),
      ),
    );
  }
}
