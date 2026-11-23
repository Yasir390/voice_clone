import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../core/controller.dart';
import '../../core/models.dart';
import '../../core/native.dart';
import '../../theme/app_theme.dart';
import '../../widgets/common.dart';

class LibraryPage extends StatefulWidget {
  const LibraryPage({super.key, required this.onCreate});
  final VoidCallback onCreate;

  @override
  State<LibraryPage> createState() => _LibraryPageState();
}

class _LibraryPageState extends State<LibraryPage> {
  String _query = '';
  bool _favoritesOnly = false;

  @override
  Widget build(BuildContext context) {
    final c = VoxlyScope.of(context);
    final q = _query.toLowerCase();
    final clips = c.clips
        .where((x) => !_favoritesOnly || x.favorite)
        .where((x) => q.isEmpty || x.text.toLowerCase().contains(q) || x.voiceName.toLowerCase().contains(q))
        .toList();
    final bottom = MediaQuery.paddingOf(context).bottom;

    return CustomScrollView(
      keyboardDismissBehavior: ScrollViewKeyboardDismissBehavior.onDrag,
      slivers: [
        SliverSafeArea(
          bottom: false,
          sliver: SliverPadding(
            padding: const EdgeInsets.fromLTRB(20, 16, 20, 0),
            sliver: SliverList.list(children: [
              Row(children: [
                Expanded(child: Text('Library', style: context.tt.headlineMedium)),
                if (c.clips.isNotEmpty)
                  RoundIconButton(
                    icon: Icons.delete_sweep_rounded,
                    tooltip: 'Clear library',
                    onPressed: () => _confirmClear(context, c),
                  ),
              ]),
              const SizedBox(height: 4),
              Text(
                c.clips.isEmpty
                    ? 'Everything you generate is saved here.'
                    : '${c.clips.length} clips · ${formatDuration(c.clips.fold(0, (a, x) => a + x.durationMs))} total',
                style: context.tt.bodySmall,
              ),
              const SizedBox(height: 16),
              if (c.clips.isNotEmpty) ...[
                Row(children: [
                  Expanded(
                    child: TextField(
                      onChanged: (v) => setState(() => _query = v),
                      decoration: const InputDecoration(
                        hintText: 'Search clips',
                        prefixIcon: Icon(Icons.search_rounded),
                        isDense: true,
                      ),
                    ),
                  ),
                  const SizedBox(width: 10),
                  FilterChip(
                    label: const Icon(Icons.favorite_rounded, size: 18),
                    selected: _favoritesOnly,
                    onSelected: (v) => setState(() => _favoritesOnly = v),
                  ),
                ]),
                const SizedBox(height: 16),
              ],
            ]),
          ),
        ),
        if (c.clips.isEmpty)
          SliverFillRemaining(hasScrollBody: false, child: _Empty(onCreate: widget.onCreate))
        else
          SliverPadding(
            padding: const EdgeInsets.symmetric(horizontal: 20),
            sliver: SliverList.separated(
              itemCount: clips.length,
              separatorBuilder: (_, _) => const SizedBox(height: 12),
              itemBuilder: (_, i) => _ClipCard(key: ValueKey(clips[i].id), clip: clips[i]),
            ),
          ),
        SliverToBoxAdapter(child: SizedBox(height: 24 + bottom)),
      ],
    );
  }

  Future<void> _confirmClear(BuildContext context, VoxlyController c) async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        title: const Text('Clear library?'),
        content: const Text('All generated clips will be permanently deleted from this device.'),
        actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, false), child: const Text('Cancel')),
          FilledButton(onPressed: () => Navigator.pop(ctx, true), child: const Text('Delete all')),
        ],
      ),
    );
    if (ok == true) await c.clearClips();
  }
}

class _Empty extends StatelessWidget {
  const _Empty({required this.onCreate});
  final VoidCallback onCreate;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(40, 0, 40, 120),
      child: Column(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Container(
            width: 96,
            height: 96,
            decoration: BoxDecoration(shape: BoxShape.circle, color: context.vx.subtle),
            child: Icon(Icons.library_music_rounded, size: 44, color: context.cs.primary),
          ),
          const SizedBox(height: 20),
          Text('No clips yet', style: context.tt.titleLarge),
          const SizedBox(height: 6),
          Text(
            'Generate speech in the Studio and it will appear here, ready to replay, share or export.',
            style: context.tt.bodySmall,
            textAlign: TextAlign.center,
          ),
          const SizedBox(height: 20),
          FilledButton.icon(onPressed: onCreate, icon: const Icon(Icons.add_rounded), label: const Text('Create a clip')),
        ],
      ),
    );
  }
}

class _ClipCard extends StatelessWidget {
  const _ClipCard({super.key, required this.clip});
  final Clip clip;

  @override
  Widget build(BuildContext context) {
    final c = VoxlyScope.read(context);
    final voice = c.voiceById(clip.voiceId);
    return Dismissible(
      key: ValueKey('d-${clip.id}'),
      direction: DismissDirection.endToStart,
      background: Container(
        alignment: Alignment.centerRight,
        padding: const EdgeInsets.only(right: 24),
        decoration: BoxDecoration(
          color: const Color(0xFFFF5C7A).withValues(alpha: 0.18),
          borderRadius: BorderRadius.circular(VX.radius),
        ),
        child: const Icon(Icons.delete_rounded, color: Color(0xFFFF5C7A)),
      ),
      onDismissed: (_) {
        HapticFeedback.mediumImpact();
        c.deleteClip(clip.id);
        showToast(context, 'Clip deleted', icon: Icons.delete_rounded);
      },
      child: ValueListenableBuilder<ClipPlayback>(
        valueListenable: c.clipPlayback,
        builder: (context, pb, _) {
          final mine = pb.id == clip.id;
          final playing = mine && pb.isPlaying;
          return VxCard(
            padding: const EdgeInsets.fromLTRB(16, 14, 8, 12),
            onTap: () => c.playClip(clip.id),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    VoiceAvatar(voice: voice, size: 28, playing: playing),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Text(
                        '${clip.voiceName} · ${formatRelative(clip.createdAt)}',
                        style: context.tt.labelMedium,
                        overflow: TextOverflow.ellipsis,
                      ),
                    ),
                    if (clip.favorite) const Icon(Icons.favorite_rounded, size: 16, color: VX.pink),
                    _menu(context, c),
                  ],
                ),
                const SizedBox(height: 8),
                Padding(
                  padding: const EdgeInsets.only(right: 8),
                  child: Text(clip.text, maxLines: 3, overflow: TextOverflow.ellipsis, style: context.tt.bodyMedium),
                ),
                const SizedBox(height: 12),
                Row(
                  children: [
                    RoundIconButton(
                      icon: playing ? Icons.pause_rounded : Icons.play_arrow_rounded,
                      size: 40,
                      filled: true,
                      tooltip: playing ? 'Pause' : 'Play',
                      onPressed: () => c.playClip(clip.id),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: mine
                          ? SliderTheme(
                              data: SliderTheme.of(context).copyWith(
                                trackHeight: 4,
                                thumbShape: const RoundSliderThumbShape(enabledThumbRadius: 7),
                                overlayShape: SliderComponentShape.noOverlay,
                              ),
                              child: Slider(
                                value: pb.progress,
                                onChanged: (v) => VoxlyNative.seekClip((v * pb.durationMs).round()),
                              ),
                            )
                          : ClipRRect(
                              borderRadius: BorderRadius.circular(4),
                              child: LinearProgressIndicator(value: 0, minHeight: 4, backgroundColor: context.vx.subtle),
                            ),
                    ),
                    const SizedBox(width: 12),
                    Text(
                      mine ? '${formatDuration(pb.positionMs)} / ${formatDuration(clip.durationMs)}' : formatDuration(clip.durationMs),
                      style: context.tt.labelMedium?.copyWith(fontFeatures: const [FontFeature.tabularFigures()]),
                    ),
                    const SizedBox(width: 8),
                  ],
                ),
              ],
            ),
          );
        },
      ),
    );
  }

  Widget _menu(BuildContext context, VoxlyController c) {
    return PopupMenuButton<String>(
      icon: Icon(Icons.more_vert_rounded, color: context.vx.muted, size: 20),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
      onSelected: (v) async {
        switch (v) {
          case 'share':
            await VoxlyNative.shareClip(clip.id);
          case 'export':
            final ok = await VoxlyNative.exportClip(clip.id);
            if (ok && context.mounted) showToast(context, 'Saved as WAV');
          case 'copy':
            await Clipboard.setData(ClipboardData(text: clip.text));
            if (context.mounted) showToast(context, 'Text copied');
          case 'fav':
            await c.toggleFavorite(clip);
          case 'delete':
            await c.deleteClip(clip.id);
        }
      },
      itemBuilder: (_) => [
        _item('share', Icons.share_rounded, 'Share'),
        _item('export', Icons.download_rounded, 'Save to device'),
        _item('copy', Icons.copy_rounded, 'Copy text'),
        _item('fav', clip.favorite ? Icons.favorite_rounded : Icons.favorite_border_rounded,
            clip.favorite ? 'Remove favorite' : 'Favorite'),
        _item('delete', Icons.delete_outline_rounded, 'Delete'),
      ],
    );
  }

  PopupMenuItem<String> _item(String v, IconData icon, String label) => PopupMenuItem(
        value: v,
        child: Row(children: [Icon(icon, size: 20), const SizedBox(width: 12), Text(label)]),
      );
}
