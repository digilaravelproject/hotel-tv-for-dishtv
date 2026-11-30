import 'dart:io';
import 'package:flutter/material.dart';

/// Rotates dynamic wallpapers loaded from hotel amenities files, API URLs,
/// or template background images with smooth animated transitions.
class ScreensaverWallpaperRotator extends StatelessWidget {
  final List<File> files;
  final List<String> urls;
  final int bgIndex;
  final String? localBgFilePath;

  const ScreensaverWallpaperRotator({
    Key? key,
    required this.files,
    required this.urls,
    required this.bgIndex,
    this.localBgFilePath,
  }) : super(key: key);

  @override
  Widget build(BuildContext context) {
    return AnimatedSwitcher(
      duration: const Duration(seconds: 1),
      child: _buildWallpaper(),
    );
  }

  Widget _buildWallpaper() {
    // 1. Dynamic downloaded hotel amenities files (e.g. amenity_*.webp)
    if (files.isNotEmpty) {
      final file = files[bgIndex % files.length];
      return Image.file(
        file,
        key: ValueKey('${file.path}$bgIndex'),
        fit: BoxFit.cover,
        width: double.infinity,
        height: double.infinity,
        errorBuilder: (_, __, ___) => Container(color: const Color(0xFF0F172A)),
      );
    }

    // 2. Dynamic hotel amenities URLs from API
    if (urls.isNotEmpty) {
      final url = urls[bgIndex % urls.length];
      return Image.network(
        url,
        key: ValueKey('$url$bgIndex'),
        fit: BoxFit.cover,
        width: double.infinity,
        height: double.infinity,
        errorBuilder: (_, __, ___) => Container(color: const Color(0xFF0F172A)),
      );
    }

    // 3. Fallback to main template background image (bgImage.png)
    if (localBgFilePath != null && File(localBgFilePath!).existsSync()) {
      return Image.file(
        File(localBgFilePath!),
        fit: BoxFit.cover,
        width: double.infinity,
        height: double.infinity,
      );
    }

    // 4. Default Dark Gradient (NO static stock images!)
    return Container(
      decoration: const BoxDecoration(
        gradient: LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: [Color(0xFF0F172A), Color(0xFF1E293B), Color(0xFF020617)],
        ),
      ),
    );
  }
}
