import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'package:flutter/foundation.dart';
import 'package:hotel/core/constants/app_constants.dart';
import 'package:hotel/core/services/storage/shared_prefs.dart';
import 'package:hotel/core/services/template/template_manager_service.dart';
import 'package:hotel/core/services/time/tv_time_service.dart';
import 'package:hotel/core/utils/logger.dart';

/// Controller managing screensaver inactivity timeout, ambient clock updates,
/// dynamic wallpaper rotations, and activity reset triggers.
class ScreensaverController extends ChangeNotifier {
  Timer? _inactivityTimer;
  Timer? _screensaverClockTimer;

  bool _showScreensaver = false;
  int _screensaverBgIndex = 0;
  String _screensaverTimeStr = '';
  List<File> _dynamicAmenitiesFiles = [];
  List<String> _dynamicAmenitiesUrls = [];
  String? _localBgFilePath;

  bool _disposed = false;
  Future<bool> Function()? isMediaOrCastActive;

  bool get showScreensaver => _showScreensaver;
  int get screensaverBgIndex => _screensaverBgIndex;
  String get screensaverTimeStr => _screensaverTimeStr;
  List<File> get dynamicAmenitiesFiles => _dynamicAmenitiesFiles;
  List<String> get dynamicAmenitiesUrls => _dynamicAmenitiesUrls;
  String? get localBgFilePath => _localBgFilePath;

  void initialize({Future<bool> Function()? isMediaActiveChecker}) {
    isMediaOrCastActive = isMediaActiveChecker;
    startInactivityTimer();
    startScreensaverClock();
    loadLocalBackgroundFile();
    loadScreensaverWallpapers();
  }

  void startInactivityTimer() {
    _inactivityTimer?.cancel();
    _inactivityTimer = Timer(AppConstants.screensaverInactivityDuration, () async {
      if (_disposed) return;
      // Active ScreenCast / Media Playback check:
      // If ScreenCast or active video/audio is running, TV is NOT idle -> postpone screensaver!
      if (isMediaOrCastActive != null) {
        final isBusy = await isMediaOrCastActive!();
        if (isBusy) {
          Logger.i(
            '[ScreensaverController] ScreenCast or active media playback detected. Postponing screensaver.',
          );
          resetInactivityTimer();
          return;
        }
      }
      if (!_disposed) {
        _showScreensaver = true;
        notifyListeners();
      }
    });
  }

  void resetInactivityTimer() {
    _inactivityTimer?.cancel();
    if (_showScreensaver && !_disposed) {
      _showScreensaver = false;
      notifyListeners();
    }
    startInactivityTimer();
  }

  /// Pauses the inactivity timer completely (e.g. when app moves to background/paused)
  void pauseInactivity() {
    _inactivityTimer?.cancel();
    _inactivityTimer = null;
  }

  /// Resets timer on user input/key press.
  /// Returns `true` if screensaver was active and absorbed the action.
  bool handleUserActivity() {
    final wasShowing = _showScreensaver;
    resetInactivityTimer();
    return wasShowing;
  }

  void startScreensaverClock() {
    _screensaverClockTimer?.cancel();
    _updateClockStr();
    _screensaverClockTimer = Timer.periodic(const Duration(seconds: 5), (_) {
      if (_disposed) return;
      _updateClockStr();
      if (_showScreensaver) {
        final totalCount =
            _dynamicAmenitiesFiles.length + _dynamicAmenitiesUrls.length;
        final maxLen = totalCount > 0 ? totalCount : 1;
        _screensaverBgIndex = (_screensaverBgIndex + 1) % maxLen;
        notifyListeners();
      }
    });
  }

  void _updateClockStr() {
    final now = TvTimeService.getCalibratedNow();
    final h = now.hour.toString().padLeft(2, '0');
    final m = now.minute.toString().padLeft(2, '0');
    _screensaverTimeStr = '$h:$m';
    notifyListeners();
  }

  Future<void> loadLocalBackgroundFile() async {
    try {
      final dir = await TemplateManagerService.getTemplateDirectory();
      final candidates = [
        'bgImage.png',
        'bg.jpg',
        'bg.png',
        'background.jpg',
        'background.png',
        'assets/bgImage.png',
        'assets/bg.jpg',
      ];
      for (final name in candidates) {
        final f = File('${dir.path}/$name');
        if (await f.exists()) {
          if (!_disposed) {
            _localBgFilePath = f.path;
            notifyListeners();
          }
          break;
        }
      }
    } catch (_) {}
  }

  Future<void> loadScreensaverWallpapers() async {
    try {
      final List<File> files = [];
      final List<String> urls = [];

      final dir = await TemplateManagerService.getTemplateDirectory();
      final rawData = SharedPrefs.getString(AppConstants.tvLoginDataKey);

      void addCandidate(dynamic raw) {
        if (raw == null) return;
        final urlStr = raw.toString().trim();
        if (urlStr.isEmpty) return;

        // 1. If path is already relative to cached_media
        if (urlStr.startsWith('cached_media/')) {
          final f = File('${dir.path}/$urlStr');
          if (f.existsSync() && !files.any((e) => e.path == f.path)) {
            files.add(f);
            return;
          }
        }

        // 2. Check if the file exists by basename inside cached_media/
        final uri = Uri.tryParse(urlStr);
        final fileName = uri != null && uri.pathSegments.isNotEmpty
            ? uri.pathSegments.last
            : '';
        if (fileName.isNotEmpty) {
          final localF = File('${dir.path}/cached_media/$fileName');
          if (localF.existsSync() && !files.any((e) => e.path == localF.path)) {
            files.add(localF);
            return;
          }
        }

        // 3. Network URL fallback
        if (urlStr.startsWith('http://') || urlStr.startsWith('https://')) {
          if (!urls.contains(urlStr)) {
            urls.add(urlStr);
          }
        }
      }

      if (rawData != null && rawData.isNotEmpty) {
        final decoded = jsonDecode(rawData);
        final dataMap = decoded['data'] is Map
            ? decoded['data'] as Map
            : (decoded is Map ? decoded : {});

        // Category 1: Hotel Images (cover_image, slider_images, facilities / hotel_gallery)
        final hotelMap = dataMap['hotel'] is Map
            ? dataMap['hotel'] as Map
            : null;
        final mediaMap = hotelMap?['media'] is Map
            ? hotelMap!['media'] as Map
            : null;
        if (mediaMap != null) {
          addCandidate(mediaMap['cover_image']);
          final sliders = mediaMap['slider_images'];
          if (sliders is List) {
            for (final s in sliders) {
              addCandidate(s);
            }
          }
        }
        final facilities = dataMap['facilities'] ?? dataMap['hotel_gallery'];
        if (facilities is List) {
          for (final f in facilities) {
            if (f is Map) addCandidate(f['image_url'] ?? f['image']);
          }
        }

        // Category 2: Room Info Images
        final roomInfoList = dataMap['room_info'] ?? dataMap['rooms'];
        if (roomInfoList is List) {
          for (final r in roomInfoList) {
            if (r is Map)
              addCandidate(r['image_url'] ?? r['image'] ?? r['photo']);
          }
        }

        // Category 3: Amenities Images
        final amenitiesList = dataMap['amenities'] ?? hotelMap?['amenities'];
        if (amenitiesList is List) {
          for (final a in amenitiesList) {
            if (a is Map)
              addCandidate(a['image_url'] ?? a['image'] ?? a['img']);
          }
        }

        // Category 4: City Info Images (our_city)
        final cityList = dataMap['our_city'] ?? dataMap['city_info'];
        if (cityList is List) {
          for (final c in cityList) {
            if (c is Map) addCandidate(c['image_url'] ?? c['image']);
          }
        }
      }

      if (!_disposed) {
        _dynamicAmenitiesFiles = files;
        _dynamicAmenitiesUrls = urls;
        notifyListeners();
      }
    } catch (e) {
      Logger.w(
        '[ScreensaverController] Failed to load screensaver wallpapers: $e',
      );
    }
  }

  @override
  void dispose() {
    _disposed = true;
    _inactivityTimer?.cancel();
    _screensaverClockTimer?.cancel();
    super.dispose();
  }
}
