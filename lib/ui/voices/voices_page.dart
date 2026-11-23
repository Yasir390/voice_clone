import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../core/controller.dart';
import '../../core/models.dart';
import '../../theme/app_theme.dart';
import '../../widgets/common.dart';
import '../../widgets/waveform.dart';
import 'clone_sheet.dart';

class VoicesPage extends StatefulWidget {
  const VoicesPage({super.key});

  @override
  State<VoicesPage> createState() => _VoicesPageState();
}

enum _Filter { all, female, male, mine }

class _VoicesPageState extends State<VoicesPage> {
  _Filter _filter = _Filter.all;

  @override
  Widget build(BuildContext context) {
    final c = VoxlyScope.of(context);
    final voices = c.voices.where((v) => switch (_filter) {
          _Filter.all => true,
          _Filter.female => v.gender == 'female',
          _Filter.male => v.gender == 'male',
          _Filter.mine => v.isCustom,
        }).toList();
    final bottom = MediaQuery.paddingOf(context).bottom;

    return CustomScrollView(
      slivers: [
        SliverSafeArea(
          bottom: false,
          sliver: SliverPadding(
            padding: const EdgeInsets.fromLTRB(20, 16, 20, 0),
            sliver: SliverList.list(children: [
              Text('Voices', style: context.tt.headlineMedium),
              const SizedBox(height: 4),
              Text('${c.voices.length} natural voices, plus any you clone.', style: context.tt.bodySmall),
              const SizedBox(height: 18),
              const _CloneHero(),
              const SizedBox(height: 18),
              SizedBox(
                height: 40,
                child: ListView(
                  scrollDirection: Axis.horizontal,
                  children: [
                    for (final f in _Filter.values) ...[
                      ChoiceChip(
                        label: Text(switch (f) {
                          _Filter.all => 'All',
                          _Filter.female => 'Female',
                          _Filter.male => 'Male',
                          _Filter.mine => 'My voices',
                        }),
                        selected: _filter == f,
                        onSelected: (_) => setState(() => _filter = f),
                      ),
                      const SizedBox(width: 8),
                    ],
                  ],
                ),
              ),
              const SizedBox(height: 14),
            ]),
          ),
        ),
        if (voices.isEmpty)
          SliverToBoxAdapter(
            child: Padding(
              padding: const EdgeInsets.all(40),
              child: Column(children: [
                Icon(Icons.mic_none_rounded, size: 48, color: context.vx.muted),
                const SizedBox(height: 12),
                Text('No cloned voices yet', style: context.tt.titleMedium),
                const SizedBox(height: 4),
                Text('Record 10 seconds of speech to create one.', style: context.tt.bodySmall),
              ]),
            ),
          )
        else
          SliverPadding(
            padding: const EdgeInsets.symmetric(horizontal: 20),
            sliver: SliverGrid.builder(
              gridDelegate: const SliverGridDelegateWithMaxCrossAxisExtent(
                maxCrossAxisExtent: 220,
                mainAxisSpacing: 12,
                crossAxisSpacing: 12,
                mainAxisExtent: 196,
              ),
              itemCount: voices.length,
              itemBuilder: (_, i) => _VoiceCard(voice: voices[i]),
            ),
          ),
        SliverToBoxAdapter(child: SizedBox(height: 24 + bottom)),
      ],
    );
  }
}

class _CloneHero extends StatelessWidget {
  const _CloneHero();

  @override
  Widget build(BuildContext context) {
    return VxCard(
      gradient: VX.brand,
      padding: const EdgeInsets.all(20),
      onTap: () => showCloneSheet(context),
      child: Row(
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text('Clone a voice',
                    style: context.tt.titleLarge?.copyWith(color: Colors.white, fontWeight: FontWeight.w800)),
                const SizedBox(height: 6),
                Text(
                  'Record ~10 seconds or import a clip. Cloning happens privately on your phone.',
                  style: context.tt.bodyMedium?.copyWith(color: Colors.white.withValues(alpha: 0.9)),
                ),
              ],
            ),
          ),
          const SizedBox(width: 12),
          Container(
            width: 56,
            height: 56,
            decoration: BoxDecoration(color: Colors.white.withValues(alpha: 0.2), shape: BoxShape.circle),
            child: const Icon(Icons.mic_rounded, color: Colors.white, size: 28),
          ),
        ],
      ),
    );
  }
}

class _VoiceCard extends StatelessWidget {
  const _VoiceCard({required this.voice});
  final Voice voice;

  @override
  Widget build(BuildContext context) {
    final c = VoxlyScope.of(context);
    final selected = c.settings.defaultVoice == voice.id;
    final previewing = c.job.isActive && c.job.previewVoiceId == voice.id;
    final grad = VX.voiceGradient(voice.id);

    return AnimatedContainer(
      duration: const Duration(milliseconds: 220),
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(VX.radius),
        gradient: selected ? grad : null,
        color: selected ? null : context.vx.cardBorder,
      ),
      padding: EdgeInsets.all(selected ? 2 : 1),
      child: Material(
        color: context.vx.card,
        borderRadius: BorderRadius.circular(VX.radius - 1),
        child: InkWell(
          borderRadius: BorderRadius.circular(VX.radius - 1),
          onTap: () {
            HapticFeedback.selectionClick();
            c.setDefaultVoice(voice.id);
          },
          onLongPress: voice.isCustom ? () => _customActions(context, c) : null,
          child: Padding(
            padding: const EdgeInsets.all(14),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    VoiceAvatar(voice: voice, size: 52, playing: previewing),
                    const Spacer(),
                    if (selected)
                      Pill('Default', color: grad.colors.first, icon: Icons.check_rounded)
                    else if (voice.isCustom)
                      InkResponse(
                        onTap: () => _customActions(context, c),
                        child: Icon(Icons.more_horiz_rounded, color: context.vx.muted),
                      ),
                  ],
                ),
                const Spacer(),
                Text(voice.name, style: context.tt.titleMedium, maxLines: 1, overflow: TextOverflow.ellipsis),
                const SizedBox(height: 2),
                Text(
                  voice.isCustom ? 'Cloned voice' : voice.tagline,
                  style: context.tt.bodySmall,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                ),
                const SizedBox(height: 10),
                Row(
                  children: [
                    Expanded(
                      child: Text(
                        voice.isCustom ? 'Mine' : voice.accent,
                        style: context.tt.labelMedium,
                        overflow: TextOverflow.ellipsis,
                      ),
                    ),
                    _PreviewButton(previewing: previewing, onTap: () => c.previewVoice(voice.id), gradient: grad),
                  ],
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  void _customActions(BuildContext context, VoxlyController c) {
    showModalBottomSheet<void>(
      context: context,
      builder: (ctx) => SafeArea(
        child: Column(mainAxisSize: MainAxisSize.min, children: [
          ListTile(
            leading: const Icon(Icons.edit_rounded),
            title: const Text('Rename'),
            onTap: () async {
              Navigator.pop(ctx);
              final name = await _askName(context, voice.name);
              if (name != null && name.trim().isNotEmpty) await c.renameVoice(voice.id, name);
            },
          ),
          ListTile(
            leading: const Icon(Icons.delete_outline_rounded, color: Color(0xFFFF5C7A)),
            title: const Text('Delete voice', style: TextStyle(color: Color(0xFFFF5C7A))),
            onTap: () async {
              Navigator.pop(ctx);
              await c.deleteVoice(voice.id);
              if (context.mounted) showToast(context, '${voice.name} deleted');
            },
          ),
          const SizedBox(height: 8),
        ]),
      ),
    );
  }

  Future<String?> _askName(BuildContext context, String current) {
    final ctl = TextEditingController(text: current);
    return showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Rename voice'),
        content: TextField(controller: ctl, autofocus: true, maxLength: 40),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Cancel')),
          FilledButton(onPressed: () => Navigator.pop(ctx, ctl.text), child: const Text('Save')),
        ],
      ),
    );
  }
}

class _PreviewButton extends StatelessWidget {
  const _PreviewButton({required this.previewing, required this.onTap, required this.gradient});
  final bool previewing;
  final VoidCallback onTap;
  final Gradient gradient;

  @override
  Widget build(BuildContext context) {
    return Tooltip(
      message: previewing ? 'Stop preview' : 'Preview',
      child: InkResponse(
        onTap: () {
          HapticFeedback.selectionClick();
          onTap();
        },
        radius: 24,
        child: Container(
          width: 36,
          height: 36,
          decoration: BoxDecoration(shape: BoxShape.circle, gradient: gradient),
          alignment: Alignment.center,
          child: previewing
              ? const EqualizerIcon(size: 14, color: Colors.white)
              : const Icon(Icons.play_arrow_rounded, color: Colors.white, size: 22),
        ),
      ),
    );
  }
}
