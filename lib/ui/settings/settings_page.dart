import 'package:flutter/material.dart';

import '../../core/controller.dart';
import '../../core/models.dart';
import '../../core/native.dart';
import '../../theme/app_theme.dart';
import '../../widgets/common.dart';
import 'credits_page.dart';

class SettingsPage extends StatelessWidget {
  const SettingsPage({super.key});

  @override
  Widget build(BuildContext context) {
    final c = VoxlyScope.of(context);
    final s = c.settings;
    final bottom = MediaQuery.paddingOf(context).bottom;

    return CustomScrollView(
      slivers: [
        SliverSafeArea(
          bottom: false,
          sliver: SliverPadding(
            padding: const EdgeInsets.fromLTRB(20, 16, 20, 0),
            sliver: SliverList.list(children: [
              Text('Settings', style: context.tt.headlineMedium),
              const SizedBox(height: 20),
              _SystemTtsCard(isDefault: c.isDefaultTts),
              const SizedBox(height: 24),

              const SectionTitle('Voice'),
              VxCard(
                padding: const EdgeInsets.fromLTRB(20, 18, 20, 18),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    _label(context, 'Quality', 'More steps sound slightly cleaner but take longer.'),
                    const SizedBox(height: 12),
                    SizedBox(
                      width: double.infinity,
                      child: SegmentedButton<int>(
                        segments: const [
                          ButtonSegment(value: 1, label: Text('Fast'), icon: Icon(Icons.bolt_rounded)),
                          ButtonSegment(value: 2, label: Text('Balanced')),
                          ButtonSegment(value: 4, label: Text('Studio')),
                        ],
                        selected: {s.quality == 3 ? 2 : s.quality},
                        onSelectionChanged: (v) => c.updateSettings({'quality': v.first}),
                        showSelectedIcon: false,
                      ),
                    ),
                    const SizedBox(height: 22),
                    Row(children: [
                      Expanded(child: _label(context, 'Expressiveness', 'Lower is steadier, higher is livelier.')),
                      Text(_expr(s.temperature), style: context.tt.titleSmall?.copyWith(color: context.cs.primary)),
                    ]),
                    Slider(
                      value: s.temperature.clamp(0.3, 1.0),
                      min: 0.3,
                      max: 1.0,
                      divisions: 14,
                      onChanged: (v) => c.updateSettings({'temperature': double.parse(v.toStringAsFixed(2))}),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 24),

              const SectionTitle('Appearance'),
              VxCard(
                padding: const EdgeInsets.all(16),
                child: SizedBox(
                  width: double.infinity,
                  child: SegmentedButton<String>(
                    segments: const [
                      ButtonSegment(value: 'system', label: Text('Auto'), icon: Icon(Icons.brightness_auto_rounded)),
                      ButtonSegment(value: 'light', label: Text('Light'), icon: Icon(Icons.light_mode_rounded)),
                      ButtonSegment(value: 'dark', label: Text('Dark'), icon: Icon(Icons.dark_mode_rounded)),
                    ],
                    selected: {s.themeMode},
                    onSelectionChanged: (v) => c.updateSettings({'themeMode': v.first}),
                    showSelectedIcon: false,
                  ),
                ),
              ),
              const SizedBox(height: 24),

              const SectionTitle('Performance'),
              VxCard(
                padding: const EdgeInsets.fromLTRB(20, 18, 20, 18),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    _label(context, 'CPU threads', 'Auto is best for most phones. Your device has ${c.cores} cores.'),
                    const SizedBox(height: 12),
                    Wrap(spacing: 8, runSpacing: 8, children: [
                      for (final t in [0, 2, 4, 6])
                        if (t <= c.cores)
                          ChoiceChip(
                            label: Text(t == 0 ? 'Auto' : '$t'),
                            selected: s.threads == t,
                            onSelected: (_) => c.updateSettings({'threads': t}),
                          ),
                    ]),
                    const SizedBox(height: 16),
                    _EngineRow(engine: c.engine),
                  ],
                ),
              ),
              const SizedBox(height: 24),

              const SectionTitle('About'),
              VxCard(
                padding: EdgeInsets.zero,
                child: Column(children: [
                  ListTile(
                    leading: const Icon(Icons.shield_moon_rounded),
                    title: const Text('Privacy'),
                    subtitle: const Text('No account, no servers. Text and voices stay on this device.'),
                  ),
                  const Divider(indent: 20, endIndent: 20),
                  ListTile(
                    leading: const Icon(Icons.favorite_rounded),
                    title: const Text('Credits & licenses'),
                    subtitle: const Text('Pocket TTS by Kyutai, sherpa-onnx, voice datasets'),
                    trailing: const Icon(Icons.chevron_right_rounded),
                    onTap: () => Navigator.of(context).push(MaterialPageRoute(builder: (_) => const CreditsPage())),
                  ),
                  const Divider(indent: 20, endIndent: 20),
                  const ListTile(
                    leading: Icon(Icons.info_outline_rounded),
                    title: Text('Version'),
                    subtitle: Text('1.0.0'),
                  ),
                ]),
              ),
              SizedBox(height: 24 + bottom),
            ]),
          ),
        ),
      ],
    );
  }

  static String _expr(double t) => t < 0.5 ? 'Calm' : t < 0.8 ? 'Natural' : 'Lively';

  Widget _label(BuildContext context, String title, String sub) => Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(title, style: context.tt.titleSmall),
          const SizedBox(height: 2),
          Text(sub, style: context.tt.bodySmall),
        ],
      );
}

class _SystemTtsCard extends StatelessWidget {
  const _SystemTtsCard({required this.isDefault});
  final bool isDefault;

  @override
  Widget build(BuildContext context) {
    return VxCard(
      gradient: isDefault ? null : VX.brand,
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(children: [
            Icon(
              isDefault ? Icons.verified_rounded : Icons.phonelink_ring_rounded,
              color: isDefault ? VX.mint : Colors.white,
            ),
            const SizedBox(width: 10),
            Expanded(
              child: Text(
                isDefault ? 'Voxly is your phone\'s voice' : 'Use Voxly everywhere',
                style: context.tt.titleMedium?.copyWith(color: isDefault ? null : Colors.white),
              ),
            ),
          ]),
          const SizedBox(height: 8),
          Text(
            isDefault
                ? 'Screen readers, e-book apps and navigation now speak with your selected Voxly voice.'
                : 'Set Voxly as the system text-to-speech engine so any app can read aloud with these voices.',
            style: context.tt.bodyMedium?.copyWith(color: isDefault ? context.vx.muted : Colors.white.withValues(alpha: 0.92)),
          ),
          const SizedBox(height: 14),
          FilledButton.tonalIcon(
            style: isDefault
                ? null
                : FilledButton.styleFrom(backgroundColor: Colors.white, foregroundColor: VX.violet),
            onPressed: VoxlyNative.openTtsSettings,
            icon: const Icon(Icons.open_in_new_rounded, size: 18),
            label: Text(isDefault ? 'Text-to-speech settings' : 'Open settings → choose Voxly'),
          ),
        ],
      ),
    );
  }
}

class _EngineRow extends StatelessWidget {
  const _EngineRow({required this.engine});
  final EngineState engine;

  @override
  Widget build(BuildContext context) {
    final (text, color) = switch (engine.status) {
      EngineStatus.ready => ('Engine ready · loaded in ${(engine.loadMs / 1000).toStringAsFixed(1)} s', VX.mint),
      EngineStatus.loading => ('Loading engine…', VX.amber),
      EngineStatus.idle => ('Engine sleeping to save memory', context.vx.muted),
      EngineStatus.failed => ('Engine error: ${engine.error ?? 'unknown'}', const Color(0xFFFF5C7A)),
    };
    return Row(children: [
      Container(width: 8, height: 8, decoration: BoxDecoration(color: color, shape: BoxShape.circle)),
      const SizedBox(width: 8),
      Expanded(child: Text(text, style: context.tt.bodySmall)),
    ]);
  }
}
