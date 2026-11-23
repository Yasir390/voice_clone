import 'package:flutter_test/flutter_test.dart';
import 'package:voxly/widgets/common.dart';

void main() {
  test('formatDuration', () {
    expect(formatDuration(0), '0:00');
    expect(formatDuration(65_000), '1:05');
  });
}
