import 'package:flutter/material.dart';

import '../../theme/app_theme.dart';
import '../../widgets/common.dart';

/// Attribution required by the CC-BY 4.0 model/voice licenses, plus OSS notices.
class CreditsPage extends StatelessWidget {
  const CreditsPage({super.key});

  static const _items = [
    (
      'Pocket TTS',
      'Kyutai',
      'Text-to-speech model. Licensed under CC BY 4.0. ONNX export by KevinAHM (CC BY 4.0).',
    ),
    (
      'sherpa-onnx',
      'k2-fsa / Next-gen Kaldi',
      'On-device inference runtime. Apache License 2.0.',
    ),
    (
      'ONNX Runtime',
      'Microsoft',
      'Machine-learning inference engine. MIT License.',
    ),
    (
      'VCTK Corpus',
      'CSTR, University of Edinburgh',
      'Voices Anna, Vera, Fantine, Charles, Paul, Éponine, Azelma, George, Mary, Jane, Michael, Eve. CC BY 4.0. Enhanced by ai-coustics for Kyutai.',
    ),
    (
      'Alba MacKenna',
      'Voice actor',
      'Voice Alba. CC BY 4.0.',
    ),
    (
      'Unmute Voice Donation Project',
      'Kyutai & volunteers',
      'Voices Marius, Javert. CC0.',
    ),
    (
      'Voice-Zero (LibriVox)',
      'OwenTyme / LibriVox volunteers',
      'Voices Bill, Peter, Stuart, Caro. CC0.',
    ),
    (
      'Plus Jakarta Sans',
      'Tokotype',
      'Typeface. SIL Open Font License 1.1.',
    ),
  ];

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('Credits & licenses')),
      body: ListView(
        padding: const EdgeInsets.fromLTRB(20, 8, 20, 32),
        children: [
          Text(
            'Voxly is built on the generous work of these researchers, voice donors and open-source projects.',
            style: context.tt.bodyMedium?.copyWith(color: context.vx.muted),
          ),
          const SizedBox(height: 20),
          for (final (name, by, desc) in _items) ...[
            VxCard(
              radius: VX.radiusSm,
              padding: const EdgeInsets.all(16),
              child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
                Text(name, style: context.tt.titleSmall),
                Text(by, style: context.tt.labelMedium),
                const SizedBox(height: 6),
                Text(desc, style: context.tt.bodySmall?.copyWith(color: context.cs.onSurface)),
              ]),
            ),
            const SizedBox(height: 10),
          ],
          const SizedBox(height: 8),
          OutlinedButton(
            onPressed: () => showLicensePage(context: context, applicationName: 'Voxly', applicationVersion: '1.0.0'),
            child: const Text('Open-source licenses'),
          ),
        ],
      ),
    );
  }
}
