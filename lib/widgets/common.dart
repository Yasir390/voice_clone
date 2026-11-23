import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../core/models.dart';
import '../theme/app_theme.dart';

/// Rounded surface card with a hairline border.
class VxCard extends StatelessWidget {
  const VxCard({super.key, required this.child, this.padding = const EdgeInsets.all(20), this.onTap, this.gradient, this.radius = VX.radius});
  final Widget child;
  final EdgeInsetsGeometry padding;
  final VoidCallback? onTap;
  final Gradient? gradient;
  final double radius;

  @override
  Widget build(BuildContext context) {
    final vx = context.vx;
    return Material(
      color: Colors.transparent,
      child: Ink(
        decoration: BoxDecoration(
          color: gradient == null ? vx.card : null,
          gradient: gradient,
          borderRadius: BorderRadius.circular(radius),
          border: gradient == null ? Border.all(color: vx.cardBorder) : null,
        ),
        child: InkWell(
          borderRadius: BorderRadius.circular(radius),
          onTap: onTap,
          child: Padding(padding: padding, child: child),
        ),
      ),
    );
  }
}

/// Big pill button with the brand gradient and a soft glow.
class GradientButton extends StatelessWidget {
  const GradientButton({super.key, required this.label, required this.icon, this.onPressed, this.height = 60, this.busy = false});
  final String label;
  final IconData icon;
  final VoidCallback? onPressed;
  final double height;
  final bool busy;

  @override
  Widget build(BuildContext context) {
    final enabled = onPressed != null;
    final vx = context.vx;
    // Disabled = solid neutral surface (never translucent: it floats over content).
    return AnimatedContainer(
      duration: const Duration(milliseconds: 220),
      decoration: BoxDecoration(
        gradient: enabled ? VX.brand : null,
        color: enabled ? null : vx.subtle,
        borderRadius: BorderRadius.circular(height / 2),
        border: enabled ? null : Border.all(color: vx.cardBorder),
        boxShadow: enabled
            ? [BoxShadow(color: VX.violet.withValues(alpha: 0.45), blurRadius: 28, offset: const Offset(0, 10))]
            : null,
      ),
      child: Material(
        color: Colors.transparent,
        child: InkWell(
          borderRadius: BorderRadius.circular(height / 2),
          onTap: enabled
              ? () {
                  HapticFeedback.lightImpact();
                  onPressed!();
                }
              : null,
          child: SizedBox(
            height: height,
            child: Row(
              mainAxisAlignment: MainAxisAlignment.center,
              children: [
                if (busy)
                  SizedBox(
                    width: 22,
                    height: 22,
                    child: CircularProgressIndicator(strokeWidth: 2.5, color: enabled ? Colors.white : vx.muted),
                  )
                else
                  Icon(icon, color: enabled ? Colors.white : vx.muted, size: 24),
                const SizedBox(width: 10),
                Text(
                  label,
                  style: context.tt.titleMedium?.copyWith(
                    color: enabled ? Colors.white : vx.muted,
                    fontWeight: FontWeight.w800,
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// Circular gradient "face" for a voice with its initial.
class VoiceAvatar extends StatelessWidget {
  const VoiceAvatar({super.key, required this.voice, this.size = 48, this.playing = false});
  final Voice voice;
  final double size;
  final bool playing;

  @override
  Widget build(BuildContext context) {
    final initial = voice.name.isEmpty ? '?' : voice.name.characters.first.toUpperCase();
    return AnimatedContainer(
      duration: const Duration(milliseconds: 250),
      width: size,
      height: size,
      decoration: BoxDecoration(
        shape: BoxShape.circle,
        gradient: VX.voiceGradient(voice.id),
        boxShadow: playing
            ? [BoxShadow(color: VX.voiceGradient(voice.id).colors.first.withValues(alpha: 0.6), blurRadius: 18)]
            : null,
      ),
      alignment: Alignment.center,
      child: voice.isCustom
          ? Icon(Icons.graphic_eq_rounded, color: Colors.white, size: size * 0.5)
          : Text(
              initial,
              style: TextStyle(color: Colors.white, fontWeight: FontWeight.w800, fontSize: size * 0.42, height: 1),
            ),
    );
  }
}

class SectionTitle extends StatelessWidget {
  const SectionTitle(this.text, {super.key, this.trailing, this.padding = const EdgeInsets.fromLTRB(4, 8, 4, 12)});
  final String text;
  final Widget? trailing;
  final EdgeInsets padding;

  @override
  Widget build(BuildContext context) => Padding(
        padding: padding,
        child: Row(
          children: [
            Expanded(
              child: Text(
                text.toUpperCase(),
                style: context.tt.labelMedium?.copyWith(letterSpacing: 1.4, fontWeight: FontWeight.w700),
              ),
            ),
            ?trailing,
          ],
        ),
      );
}

/// Small rounded label (e.g. "Female · American").
class Pill extends StatelessWidget {
  const Pill(this.text, {super.key, this.color, this.icon});
  final String text;
  final Color? color;
  final IconData? icon;

  @override
  Widget build(BuildContext context) {
    final c = color ?? context.vx.muted;
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
      decoration: BoxDecoration(color: c.withValues(alpha: 0.14), borderRadius: BorderRadius.circular(99)),
      child: Row(mainAxisSize: MainAxisSize.min, children: [
        if (icon != null) ...[Icon(icon, size: 13, color: c), const SizedBox(width: 4)],
        Text(text, style: context.tt.labelSmall?.copyWith(color: c, fontWeight: FontWeight.w700)),
      ]),
    );
  }
}

/// Circular icon button on a subtle surface.
class RoundIconButton extends StatelessWidget {
  const RoundIconButton({super.key, required this.icon, this.onPressed, this.size = 44, this.tooltip, this.filled = false, this.color});
  final IconData icon;
  final VoidCallback? onPressed;
  final double size;
  final String? tooltip;
  final bool filled;
  final Color? color;

  @override
  Widget build(BuildContext context) {
    final bg = filled ? (color ?? context.cs.primary) : context.vx.subtle;
    final fg = filled ? Colors.white : (color ?? context.cs.onSurface);
    final btn = Material(
      color: bg,
      shape: const CircleBorder(),
      child: InkWell(
        customBorder: const CircleBorder(),
        onTap: onPressed == null
            ? null
            : () {
                HapticFeedback.selectionClick();
                onPressed!();
              },
        child: SizedBox(width: size, height: size, child: Icon(icon, size: size * 0.48, color: fg)),
      ),
    );
    return tooltip == null ? btn : Tooltip(message: tooltip!, child: btn);
  }
}

String formatDuration(int ms) {
  final s = (ms / 1000).round();
  final m = s ~/ 60;
  final r = s % 60;
  return '$m:${r.toString().padLeft(2, '0')}';
}

String formatRelative(int epochMs) {
  final d = DateTime.now().difference(DateTime.fromMillisecondsSinceEpoch(epochMs));
  if (d.inMinutes < 1) return 'Just now';
  if (d.inHours < 1) return '${d.inMinutes}m ago';
  if (d.inDays < 1) return '${d.inHours}h ago';
  if (d.inDays < 7) return '${d.inDays}d ago';
  final dt = DateTime.fromMillisecondsSinceEpoch(epochMs);
  const months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
  return '${months[dt.month - 1]} ${dt.day}';
}

void showToast(BuildContext context, String message, {IconData icon = Icons.check_circle_rounded}) {
  ScaffoldMessenger.of(context)
    ..hideCurrentSnackBar()
    ..showSnackBar(SnackBar(
      content: Row(children: [
        Icon(icon, color: Colors.white, size: 20),
        const SizedBox(width: 12),
        Expanded(child: Text(message)),
      ]),
      duration: const Duration(seconds: 2),
    ));
}
