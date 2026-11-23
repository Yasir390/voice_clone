import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'core/controller.dart';
import 'theme/app_theme.dart';
import 'ui/shell.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  SystemChrome.setEnabledSystemUIMode(SystemUiMode.edgeToEdge);
  final controller = VoxlyController()..init();
  runApp(VoxlyApp(controller: controller));
}

class VoxlyApp extends StatelessWidget {
  const VoxlyApp({super.key, required this.controller});
  final VoxlyController controller;

  @override
  Widget build(BuildContext context) {
    return VoxlyScope(
      controller: controller,
      child: ListenableBuilder(
        listenable: controller,
        builder: (context, _) => MaterialApp(
          title: 'Voxly',
          debugShowCheckedModeBanner: false,
          theme: AppTheme.light(),
          darkTheme: AppTheme.dark(),
          themeMode: controller.themeMode,
          home: const AppShell(),
        ),
      ),
    );
  }
}
