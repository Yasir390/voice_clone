import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter/scheduler.dart';

import '../core/models.dart';
import '../theme/app_theme.dart';

/// Live, mirrored bar visualiser driven by the native 30 Hz level telemetry.
///
/// Repaints through a [Listenable] only — no widget rebuilds — and interpolates
/// between ticks with a [Ticker] so motion stays at display refresh rate.
class LiveWaveform extends StatefulWidget {
  const LiveWaveform({super.key, required this.tick, this.bars = 48, this.height = 96, this.active = true});
  final ValueNotifier<Tick> tick;
  final int bars;
  final double height;
  final bool active;

  @override
  State<LiveWaveform> createState() => _LiveWaveformState();
}

class _LiveWaveformState extends State<LiveWaveform> with SingleTickerProviderStateMixin {
  late final List<double> _target = List.filled(widget.bars, 0.0);
  late final List<double> _shown = List.filled(widget.bars, 0.0);
  final _repaint = _Repaint();
  late final Ticker _ticker = createTicker(_onFrame);
  Duration _last = Duration.zero;

  @override
  void initState() {
    super.initState();
    widget.tick.addListener(_onTick);
    _ticker.start();
  }

  @override
  void didUpdateWidget(covariant LiveWaveform old) {
    super.didUpdateWidget(old);
    if (old.tick != widget.tick) {
      old.tick.removeListener(_onTick);
      widget.tick.addListener(_onTick);
    }
  }

  void _onTick() {
    final t = widget.tick.value;
    // Shift history left and push the new level on the right.
    for (var i = 0; i < _target.length - 1; i++) {
      _target[i] = _target[i + 1];
    }
    final level = t.paused ? 0.0 : t.level;
    _target[_target.length - 1] = math.pow(level, 0.7).toDouble();
    if (!_ticker.isActive) {
      _last = Duration.zero;
      _ticker.start();
    }
  }

  void _onFrame(Duration now) {
    final dt = _last == Duration.zero ? 0.016 : ((now - _last).inMicroseconds / 1e6).clamp(0.0, 0.05);
    _last = now;
    var moving = false;
    final idle = !widget.active || widget.tick.value.id == null;
    for (var i = 0; i < _shown.length; i++) {
      // Idle: settle into a calm static "resting wave" shape.
      final goal = idle ? 0.06 + 0.06 * (0.5 + 0.5 * math.sin(i * 0.45)) : _target[i];
      final next = _shown[i] + (goal - _shown[i]) * math.min(1.0, dt * 14);
      if ((next - _shown[i]).abs() > 0.0008) moving = true;
      _shown[i] = next;
    }
    _repaint.ping();
    // Nothing left to animate → stop the ticker (zero idle CPU / battery).
    if (idle && !moving) _ticker.stop();
  }

  @override
  void dispose() {
    widget.tick.removeListener(_onTick);
    _ticker.dispose();
    _repaint.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return RepaintBoundary(
      child: SizedBox(
        height: widget.height,
        width: double.infinity,
        child: CustomPaint(
          painter: _WavePainter(_shown, _repaint, context.isDark ? Colors.white10 : Colors.black12),
        ),
      ),
    );
  }
}

class _Repaint extends ChangeNotifier {
  void ping() => notifyListeners();
}

class _WavePainter extends CustomPainter {
  _WavePainter(this.values, Listenable repaint, this.baseline) : super(repaint: repaint);
  final List<double> values;
  final Color baseline;

  @override
  void paint(Canvas canvas, Size size) {
    final n = values.length;
    final gap = size.width / n;
    final w = math.max(2.0, gap * 0.55);
    final mid = size.height / 2;
    final shader = VX.brand.createShader(Offset.zero & size);
    final paint = Paint()
      ..shader = shader
      ..strokeCap = StrokeCap.round
      ..strokeWidth = w;
    for (var i = 0; i < n; i++) {
      // Fade the oldest bars on the left for a sense of motion.
      final fade = 0.35 + 0.65 * (i / (n - 1));
      final h = math.max(w, values[i] * size.height * 0.92 * fade);
      final x = gap * i + gap / 2;
      canvas.drawLine(Offset(x, mid - h / 2), Offset(x, mid + h / 2), paint);
    }
  }

  @override
  bool shouldRepaint(covariant _WavePainter old) => false;
}

/// Small animated equaliser icon used on "now playing" items.
class EqualizerIcon extends StatefulWidget {
  const EqualizerIcon({super.key, this.color, this.size = 18});
  final Color? color;
  final double size;

  @override
  State<EqualizerIcon> createState() => _EqualizerIconState();
}

class _EqualizerIconState extends State<EqualizerIcon> with SingleTickerProviderStateMixin {
  late final AnimationController _c = AnimationController(vsync: this, duration: const Duration(milliseconds: 900))..repeat();

  @override
  void dispose() {
    _c.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final color = widget.color ?? context.cs.primary;
    return SizedBox.square(
      dimension: widget.size,
      child: AnimatedBuilder(
        animation: _c,
        builder: (_, _) => CustomPaint(painter: _EqPainter(_c.value, color)),
      ),
    );
  }
}

class _EqPainter extends CustomPainter {
  _EqPainter(this.t, this.color);
  final double t;
  final Color color;

  @override
  void paint(Canvas canvas, Size size) {
    final p = Paint()
      ..color = color
      ..strokeCap = StrokeCap.round
      ..strokeWidth = size.width / 5;
    for (var i = 0; i < 3; i++) {
      final v = 0.3 + 0.7 * (0.5 + 0.5 * math.sin((t + i * 0.27) * 2 * math.pi));
      final x = size.width * (0.2 + i * 0.3);
      canvas.drawLine(Offset(x, size.height), Offset(x, size.height * (1 - v)), p);
    }
  }

  @override
  bool shouldRepaint(covariant _EqPainter old) => old.t != t || old.color != color;
}
