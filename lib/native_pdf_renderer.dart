import 'dart:io';

import 'package:flutter/services.dart';

/// Eine gerenderte Seite als JPEG. Seitengröße in Punkt (1/72 Zoll).
class RenderedPage {
  const RenderedPage({
    required this.jpeg,
    required this.pixelWidth,
    required this.pixelHeight,
    required this.pageWidth,
    required this.pageHeight,
  });

  final Uint8List jpeg;
  final int pixelWidth;
  final int pixelHeight;
  final double pageWidth;
  final double pageHeight;
}

/// Die PDF ist passwortgeschützt und kann nicht geöffnet werden.
class PdfPasswordException implements Exception {
  const PdfPasswordException();
}

/// Rendert PDF-Seiten mit dem in Android eingebauten PdfRenderer
/// (siehe PdfPageRenderer.kt). Bewusst ohne PDF-Bibliothek mit vorgefertigten
/// Binärdateien, damit die App vollständig aus dem Quellcode baubar ist.
class NativePdfRenderer {
  NativePdfRenderer._(this._channel, this.pageCount);

  final MethodChannel _channel;

  /// Anzahl der Seiten im Dokument.
  final int pageCount;

  static bool get isSupported => Platform.isAndroid;

  /// Öffnet die PDF unter [path]. Es ist immer nur ein Dokument offen.
  static Future<NativePdfRenderer> open(
    MethodChannel channel,
    String path,
  ) async {
    if (!isSupported) {
      throw UnsupportedError('PDF rendering is only available on Android');
    }
    try {
      final int? count = await channel.invokeMethod<int>('openPdf', {
        'path': path,
      });
      return NativePdfRenderer._(channel, count ?? 0);
    } on PlatformException catch (e) {
      if (e.code == 'password') throw const PdfPasswordException();
      rethrow;
    }
  }

  /// Rendert Seite [index] (ab 0) als JPEG.
  Future<RenderedPage> renderPage(
    int index, {
    required double dpi,
    required int maxPixels,
    required int quality,
  }) async {
    final Map<Object?, Object?>? m = await _channel
        .invokeMethod<Map<Object?, Object?>>('renderPage', {
          'index': index,
          'dpi': dpi,
          'maxPixels': maxPixels,
          'quality': quality,
        });
    if (m == null) throw StateError('No result for page ${index + 1}');
    return RenderedPage(
      jpeg: m['jpeg']! as Uint8List,
      pixelWidth: m['pixelWidth']! as int,
      pixelHeight: m['pixelHeight']! as int,
      pageWidth: (m['pageWidth']! as num).toDouble(),
      pageHeight: (m['pageHeight']! as num).toDouble(),
    );
  }

  Future<void> close() => _channel.invokeMethod<void>('closePdf');
}
