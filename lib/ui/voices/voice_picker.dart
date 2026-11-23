import 'package:flutter/material.dart';

import '../../core/controller.dart';
import '../../core/models.dart';
import '../../theme/app_theme.dart';
import '../../widgets/common.dart';

Future<void> showVoicePicker(BuildContext context) {
  return showModalBottomSheet<void>(
    context: context,
    isScrollControlled: true,
    useSafeArea: true,
    builder: (ctx) => DraggableScrollableSheet(
      expand: false,
      initialChildSize: 0.72,
      minChildSize: 0.4,
      maxChildSize: 0.95,
      builder: (ctx, scroll) => _VoicePickerBody(scroll: scroll),
    ),
  );
}

class _VoicePickerBody extends StatelessWidget {
  const _VoicePickerBody({required this.scroll});
  final ScrollController scroll;

  @override
  Widget build(BuildContext context) {
    final c = VoxlyScope.of(context);
    final voices = [...c.voices.where((v) => v.isCustom), ...c.voices.where((v) => v.builtin)];
    return Column(
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(24, 0, 24, 8),
          child: Row(children: [
            Text('Choose a voice', style: context.tt.titleLarge),
            const Spacer(),
            Text('${voices.length} voices', style: context.tt.labelMedium),
          ]),
        ),
        Expanded(
          child: ListView.builder(
            controller: scroll,
            padding: const EdgeInsets.fromLTRB(12, 4, 12, 24),
            itemCount: voices.length,
            itemBuilder: (_, i) => VoiceTile(
              voice: voices[i],
              selected: voices[i].id == c.settings.defaultVoice,
              onTap: () {
                c.setDefaultVoice(voices[i].id);
                Navigator.pop(context);
              },
            ),
          ),
        ),
      ],
    );
  }
}

/// List row for a voice with a preview button.
class VoiceTile extends StatelessWidget {
  const VoiceTile({super.key, required this.voice, required this.selected, required this.onTap});
  final Voice voice;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final c = VoxlyScope.of(context);
    final previewing = c.job.isActive && c.job.previewVoiceId == voice.id;
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 3),
      child: Material(
        color: selected ? context.cs.primary.withValues(alpha: context.isDark ? 0.16 : 0.08) : Colors.transparent,
        borderRadius: BorderRadius.circular(VX.radiusSm),
        child: InkWell(
          borderRadius: BorderRadius.circular(VX.radiusSm),
          onTap: onTap,
          child: Padding(
            padding: const EdgeInsets.all(10),
            child: Row(
              children: [
                VoiceAvatar(voice: voice, size: 46, playing: previewing),
                const SizedBox(width: 14),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(children: [
                        Flexible(child: Text(voice.name, style: context.tt.titleMedium, overflow: TextOverflow.ellipsis)),
                        if (selected) ...[
                          const SizedBox(width: 6),
                          Icon(Icons.check_circle_rounded, size: 18, color: context.cs.primary),
                        ],
                      ]),
                      const SizedBox(height: 2),
                      Text(voiceSubtitle(voice), style: context.tt.bodySmall, maxLines: 1, overflow: TextOverflow.ellipsis),
                    ],
                  ),
                ),
                const SizedBox(width: 8),
                RoundIconButton(
                  icon: previewing ? Icons.stop_rounded : Icons.play_arrow_rounded,
                  size: 40,
                  tooltip: 'Preview ${voice.name}',
                  onPressed: () => c.previewVoice(voice.id),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

String voiceSubtitle(Voice v) {
  if (v.isCustom) return 'Cloned voice';
  final g = v.gender.isEmpty ? '' : '${v.gender[0].toUpperCase()}${v.gender.substring(1)} · ';
  return '$g${v.accent} · ${v.tagline}';
}
