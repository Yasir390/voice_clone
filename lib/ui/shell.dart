import 'dart:async';
import 'dart:ui';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../core/controller.dart';
import '../theme/app_theme.dart';
import '../widgets/common.dart';
import 'library/library_page.dart';
import 'settings/settings_page.dart';
import 'studio/studio_page.dart';
import 'voices/voices_page.dart';

class AppShell extends StatefulWidget {
  const AppShell({super.key});

  @override
  State<AppShell> createState() => _AppShellState();
}

class _AppShellState extends State<AppShell> {
  int _index = 0;
  final _studioKey = GlobalKey<StudioPageState>();
  StreamSubscription<String>? _shared;
  StreamSubscription<String>? _messages;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (_shared != null) return;
    final c = VoxlyScope.read(context);
    _shared = c.sharedText.listen((text) {
      setState(() => _index = 0);
      // Wait a frame so the studio is mounted, then load + speak the text.
      WidgetsBinding.instance.addPostFrameCallback((_) => _studioKey.currentState?.receiveSharedText(text));
    });
    _messages = c.messages.listen((m) {
      if (mounted) showToast(context, m, icon: Icons.info_outline_rounded);
    });
  }

  @override
  void dispose() {
    _shared?.cancel();
    _messages?.cancel();
    super.dispose();
  }

  void _go(int i) {
    if (i == _index) return;
    HapticFeedback.selectionClick();
    setState(() => _index = i);
  }

  @override
  Widget build(BuildContext context) {
    final c = VoxlyScope.of(context);
    return AnnotatedRegion(
      value: AppTheme.overlayFor(Theme.of(context).brightness),
      child: Scaffold(
        extendBody: true,
        body: !c.ready
            ? const _Splash()
            : c.engine.modelMissing || !c.modelInstalled
                ? const _ModelMissing()
                : Stack(
                    children: [
                      const _Backdrop(),
                      IndexedStack(
                        index: _index,
                        children: [
                          StudioPage(key: _studioKey, onOpenVoices: () => _go(1)),
                          const VoicesPage(),
                          LibraryPage(onCreate: () => _go(0)),
                          const SettingsPage(),
                        ],
                      ),
                    ],
                  ),
        bottomNavigationBar: c.ready && c.modelInstalled ? _NavBar(index: _index, onTap: _go) : null,
      ),
    );
  }
}

/// Soft brand-coloured glows behind the content.
class _Backdrop extends StatelessWidget {
  const _Backdrop();

  @override
  Widget build(BuildContext context) {
    final dark = context.isDark;
    return IgnorePointer(
      child: RepaintBoundary(
        child: Stack(children: [
          Positioned(
            top: -140,
            left: -100,
            child: _glow(VX.violet.withValues(alpha: dark ? 0.35 : 0.18), 380),
          ),
          Positioned(
            top: 60,
            right: -160,
            child: _glow(VX.pink.withValues(alpha: dark ? 0.22 : 0.12), 340),
          ),
        ]),
      ),
    );
  }

  Widget _glow(Color c, double size) => Container(
        width: size,
        height: size,
        decoration: BoxDecoration(
          shape: BoxShape.circle,
          gradient: RadialGradient(colors: [c, c.withValues(alpha: 0)]),
        ),
      );
}

class _NavBar extends StatelessWidget {
  const _NavBar({required this.index, required this.onTap});
  final int index;
  final ValueChanged<int> onTap;

  static const _items = [
    (Icons.graphic_eq_rounded, Icons.graphic_eq_rounded, 'Studio'),
    (Icons.record_voice_over_outlined, Icons.record_voice_over_rounded, 'Voices'),
    (Icons.library_music_outlined, Icons.library_music_rounded, 'Library'),
    (Icons.tune_outlined, Icons.tune_rounded, 'Settings'),
  ];

  @override
  Widget build(BuildContext context) {
    final vx = context.vx;
    final bottom = MediaQuery.paddingOf(context).bottom;
    return Padding(
      padding: EdgeInsets.fromLTRB(16, 0, 16, bottom + 12),
      child: ClipRRect(
        borderRadius: BorderRadius.circular(30),
        child: BackdropFilter(
          filter: ImageFilter.blur(sigmaX: 24, sigmaY: 24),
          child: Container(
            height: 68,
            decoration: BoxDecoration(
              color: vx.card.withValues(alpha: context.isDark ? 0.78 : 0.88),
              borderRadius: BorderRadius.circular(30),
              border: Border.all(color: vx.cardBorder),
            ),
            child: Row(
              children: [
                for (var i = 0; i < _items.length; i++)
                  Expanded(
                    child: _NavItem(
                      icon: index == i ? _items[i].$2 : _items[i].$1,
                      label: _items[i].$3,
                      selected: index == i,
                      onTap: () => onTap(i),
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

class _NavItem extends StatelessWidget {
  const _NavItem({required this.icon, required this.label, required this.selected, required this.onTap});
  final IconData icon;
  final String label;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final muted = context.vx.muted;
    return Semantics(
      selected: selected,
      button: true,
      label: label,
      child: InkResponse(
        onTap: onTap,
        radius: 36,
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            AnimatedContainer(
              duration: const Duration(milliseconds: 260),
              curve: Curves.easeOutCubic,
              padding: EdgeInsets.symmetric(horizontal: selected ? 18 : 12, vertical: 5),
              decoration: BoxDecoration(
                gradient: selected ? VX.brand : null,
                borderRadius: BorderRadius.circular(99),
              ),
              child: Icon(icon, size: 22, color: selected ? Colors.white : muted),
            ),
            const SizedBox(height: 4),
            AnimatedDefaultTextStyle(
              duration: const Duration(milliseconds: 200),
              style: context.tt.labelSmall!.copyWith(
                color: selected ? context.cs.onSurface : muted,
                fontWeight: selected ? FontWeight.w800 : FontWeight.w600,
              ),
              child: Text(label),
            ),
          ],
        ),
      ),
    );
  }
}

class _Splash extends StatelessWidget {
  const _Splash();

  @override
  Widget build(BuildContext context) => const Center(child: CircularProgressIndicator());
}

class _ModelMissing extends StatelessWidget {
  const _ModelMissing();

  @override
  Widget build(BuildContext context) {
    return SafeArea(
      child: Padding(
        padding: const EdgeInsets.all(32),
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            Container(
              width: 88,
              height: 88,
              decoration: const BoxDecoration(shape: BoxShape.circle, gradient: VX.brand),
              child: const Icon(Icons.cloud_download_rounded, color: Colors.white, size: 40),
            ),
            const SizedBox(height: 28),
            Text('Voice model not found', style: context.tt.headlineSmall, textAlign: TextAlign.center),
            const SizedBox(height: 12),
            Text(
              'Voxly\'s on-device voice model is installed by Google Play together with the app. '
              'Please reinstall Voxly from Google Play to restore it.',
              style: context.tt.bodyMedium?.copyWith(color: context.vx.muted),
              textAlign: TextAlign.center,
            ),
          ],
        ),
      ),
    );
  }
}
