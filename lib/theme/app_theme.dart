import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

/// Voxly design tokens.
class VX {
  static const violet = Color(0xFF6D4BFF);
  static const purple = Color(0xFFA64BF0);
  static const pink = Color(0xFFFF5FA2);
  static const cyan = Color(0xFF3FD7F2);
  static const mint = Color(0xFF3EE6A8);
  static const amber = Color(0xFFFFB547);

  static const brand = LinearGradient(
    colors: [violet, purple, pink],
    begin: Alignment.topLeft,
    end: Alignment.bottomRight,
  );

  static const radius = 24.0;
  static const radiusSm = 16.0;

  /// Deterministic two-tone gradient per voice id, so every voice has a recognisable "face".
  static LinearGradient voiceGradient(String id) {
    const palettes = [
      [Color(0xFF6D4BFF), Color(0xFF3FD7F2)],
      [Color(0xFFFF5FA2), Color(0xFFFFB547)],
      [Color(0xFF3EE6A8), Color(0xFF3F8CF2)],
      [Color(0xFFA64BF0), Color(0xFFFF5FA2)],
      [Color(0xFFFF7A59), Color(0xFFFFC94D)],
      [Color(0xFF2EC5CE), Color(0xFF6D4BFF)],
      [Color(0xFFE94BA8), Color(0xFF7B5CFF)],
      [Color(0xFF52D17C), Color(0xFF2EC5CE)],
    ];
    final h = id.codeUnits.fold<int>(7, (a, c) => (a * 31 + c) & 0x7fffffff);
    final p = palettes[h % palettes.length];
    return LinearGradient(colors: p, begin: Alignment.topLeft, end: Alignment.bottomRight);
  }
}

/// Extra semantic colours that Material's ColorScheme doesn't cover.
@immutable
class VXColors extends ThemeExtension<VXColors> {
  const VXColors({
    required this.background,
    required this.card,
    required this.cardBorder,
    required this.muted,
    required this.subtle,
    required this.glow,
  });

  final Color background;
  final Color card;
  final Color cardBorder;
  final Color muted;
  final Color subtle;
  final Color glow;

  static const dark = VXColors(
    background: Color(0xFF0E0B1F),
    card: Color(0xFF17132E),
    cardBorder: Color(0x1FFFFFFF),
    muted: Color(0xFFA19CC2),
    subtle: Color(0xFF221D42),
    glow: Color(0x666D4BFF),
  );

  static const light = VXColors(
    background: Color(0xFFF6F4FF),
    card: Color(0xFFFFFFFF),
    cardBorder: Color(0x14281A6B),
    muted: Color(0xFF6E6891),
    subtle: Color(0xFFEDE9FF),
    glow: Color(0x336D4BFF),
  );

  @override
  VXColors copyWith() => this;

  @override
  VXColors lerp(ThemeExtension<VXColors>? other, double t) {
    if (other is! VXColors) return this;
    return VXColors(
      background: Color.lerp(background, other.background, t)!,
      card: Color.lerp(card, other.card, t)!,
      cardBorder: Color.lerp(cardBorder, other.cardBorder, t)!,
      muted: Color.lerp(muted, other.muted, t)!,
      subtle: Color.lerp(subtle, other.subtle, t)!,
      glow: Color.lerp(glow, other.glow, t)!,
    );
  }
}

extension VXContext on BuildContext {
  VXColors get vx => Theme.of(this).extension<VXColors>()!;
  ColorScheme get cs => Theme.of(this).colorScheme;
  TextTheme get tt => Theme.of(this).textTheme;
  bool get isDark => Theme.of(this).brightness == Brightness.dark;
}

class AppTheme {
  static ThemeData dark() => _build(Brightness.dark);
  static ThemeData light() => _build(Brightness.light);

  static ThemeData _build(Brightness b) {
    final dark = b == Brightness.dark;
    final vx = dark ? VXColors.dark : VXColors.light;
    final fg = dark ? Colors.white : const Color(0xFF16112F);

    final scheme = ColorScheme.fromSeed(
      seedColor: VX.violet,
      brightness: b,
      primary: dark ? const Color(0xFF9B83FF) : VX.violet,
      secondary: VX.pink,
      tertiary: VX.cyan,
      surface: vx.card,
      onSurface: fg,
      error: const Color(0xFFFF5C7A),
    );

    final base = ThemeData(
      useMaterial3: true,
      brightness: b,
      colorScheme: scheme,
      fontFamily: 'Jakarta',
      scaffoldBackgroundColor: vx.background,
      extensions: [vx],
      splashFactory: InkSparkle.splashFactory,
    );

    final text = base.textTheme.apply(bodyColor: fg, displayColor: fg).copyWith(
          displaySmall: base.textTheme.displaySmall?.copyWith(fontWeight: FontWeight.w800, letterSpacing: -1.2, color: fg),
          headlineMedium: base.textTheme.headlineMedium?.copyWith(fontWeight: FontWeight.w800, letterSpacing: -0.8, color: fg),
          headlineSmall: base.textTheme.headlineSmall?.copyWith(fontWeight: FontWeight.w700, letterSpacing: -0.5, color: fg),
          titleLarge: base.textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w700, letterSpacing: -0.3, color: fg),
          titleMedium: base.textTheme.titleMedium?.copyWith(fontWeight: FontWeight.w700, color: fg),
          titleSmall: base.textTheme.titleSmall?.copyWith(fontWeight: FontWeight.w600, color: fg),
          bodyLarge: base.textTheme.bodyLarge?.copyWith(height: 1.5, color: fg),
          bodyMedium: base.textTheme.bodyMedium?.copyWith(height: 1.45, color: fg),
          bodySmall: base.textTheme.bodySmall?.copyWith(color: vx.muted),
          labelLarge: base.textTheme.labelLarge?.copyWith(fontWeight: FontWeight.w700, letterSpacing: 0.1),
          labelMedium: base.textTheme.labelMedium?.copyWith(fontWeight: FontWeight.w600, color: vx.muted),
        );

    return base.copyWith(
      textTheme: text,
      appBarTheme: AppBarTheme(
        backgroundColor: Colors.transparent,
        elevation: 0,
        scrolledUnderElevation: 0,
        centerTitle: false,
        titleTextStyle: text.titleLarge,
        systemOverlayStyle: _overlay(dark),
      ),
      cardTheme: CardThemeData(
        color: vx.card,
        elevation: 0,
        margin: EdgeInsets.zero,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(VX.radius),
          side: BorderSide(color: vx.cardBorder),
        ),
      ),
      bottomSheetTheme: BottomSheetThemeData(
        backgroundColor: vx.background,
        surfaceTintColor: Colors.transparent,
        showDragHandle: true,
        dragHandleColor: vx.muted.withValues(alpha: 0.4),
        shape: const RoundedRectangleBorder(borderRadius: BorderRadius.vertical(top: Radius.circular(28))),
      ),
      dialogTheme: DialogThemeData(
        backgroundColor: vx.card,
        surfaceTintColor: Colors.transparent,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(28)),
      ),
      snackBarTheme: SnackBarThemeData(
        behavior: SnackBarBehavior.floating,
        backgroundColor: dark ? const Color(0xFF2A2450) : const Color(0xFF1E1840),
        contentTextStyle: text.bodyMedium?.copyWith(color: Colors.white),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
      ),
      sliderTheme: SliderThemeData(
        trackHeight: 6,
        activeTrackColor: scheme.primary,
        inactiveTrackColor: vx.subtle,
        thumbColor: Colors.white,
        overlayColor: scheme.primary.withValues(alpha: 0.12),
        thumbShape: const RoundSliderThumbShape(enabledThumbRadius: 10, elevation: 3),
      ),
      inputDecorationTheme: InputDecorationTheme(
        filled: true,
        fillColor: vx.subtle,
        border: OutlineInputBorder(borderRadius: BorderRadius.circular(VX.radiusSm), borderSide: BorderSide.none),
        hintStyle: TextStyle(color: vx.muted),
      ),
      chipTheme: ChipThemeData(
        backgroundColor: vx.subtle,
        selectedColor: scheme.primary.withValues(alpha: dark ? 0.28 : 0.16),
        side: BorderSide.none,
        shape: const StadiumBorder(),
        labelStyle: text.labelLarge?.copyWith(color: fg),
        showCheckmark: false,
        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
      ),
      segmentedButtonTheme: SegmentedButtonThemeData(
        style: ButtonStyle(
          side: WidgetStatePropertyAll(BorderSide(color: vx.cardBorder)),
          textStyle: WidgetStatePropertyAll(text.labelLarge),
        ),
      ),
      listTileTheme: ListTileThemeData(
        iconColor: vx.muted,
        titleTextStyle: text.titleSmall,
        subtitleTextStyle: text.bodySmall,
        contentPadding: const EdgeInsets.symmetric(horizontal: 20, vertical: 2),
      ),
      dividerTheme: DividerThemeData(color: vx.cardBorder, thickness: 1, space: 1),
      pageTransitionsTheme: const PageTransitionsTheme(builders: {
        TargetPlatform.android: PredictiveBackPageTransitionsBuilder(),
      }),
    );
  }

  static SystemUiOverlayStyle _overlay(bool dark) => (dark ? SystemUiOverlayStyle.light : SystemUiOverlayStyle.dark)
      .copyWith(statusBarColor: Colors.transparent, systemNavigationBarColor: Colors.transparent);

  static SystemUiOverlayStyle overlayFor(Brightness b) => _overlay(b == Brightness.dark);
}
