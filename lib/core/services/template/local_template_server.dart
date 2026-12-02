import 'dart:io';
import 'dart:convert';
import 'package:path/path.dart' as p;
import 'template_manager_service.dart';
import '../../utils/logger.dart';
import '../../constants/app_constants.dart';
import '../storage/shared_prefs.dart';

class LocalTemplateServer {
  static HttpServer? _server;
  static int? _port;
  static int _refCount = 0;

  static Future<int> get port async {
    while (_port == null) {
      await Future.delayed(const Duration(milliseconds: 50));
    }
    return _port!;
  }

  static Future<void> start() async {
    _refCount++;
    if (_server != null) {
      try {
        await _server!.close(force: true);
      } catch (_) {}
      _server = null;
      _port = null;
    }

    try {
      final dir = await TemplateManagerService.getTemplateDirectory();
      final dirPath = dir.path;

      try {
        _server = await HttpServer.bind(
          InternetAddress.anyIPv4,
          40441,
          shared: true,
        );
      } catch (e) {
        try {
          _server = await HttpServer.bind(
            InternetAddress.loopbackIPv4,
            40441,
            shared: true,
          );
        } catch (_) {
          Logger.w('[LocalServer] Port 40441 busy, binding to dynamic port: $e');
          _server = await HttpServer.bind(
            InternetAddress.anyIPv4,
            0,
            shared: true,
          );
        }
      }
      _port = _server!.port;

      Logger.i('[LocalServer] Started on http://127.0.0.1:$_port');

      _server!.listen((HttpRequest request) async {
        var filePath = request.uri.path;
        if (filePath == '/local-video') {
          await _serveLocalVideo(request);
          return;
        }
        if (filePath.isEmpty || filePath == '/') {
          filePath = 'index.html';
        } else {
          filePath = filePath.replaceAll(RegExp(r'^/+'), '');
        }

        final fullPath = p.join(dirPath, filePath);

        if (!fullPath.startsWith(dirPath)) {
          request.response.statusCode = 403;
          request.response.close();
          return;
        }

        var file = File(fullPath);
        if (!file.existsSync()) {
          final rootDir = Directory(dirPath);
          if (await rootDir.exists()) {
            // 1. Check if unzipped into single child root directory
            try {
              final list = await rootDir.list(recursive: false).toList();
              if (list.length == 1 && list.first is Directory) {
                final altPath = p.join(list.first.path, filePath);
                final altFile = File(altPath);
                if (await altFile.exists()) {
                  file = altFile;
                }
              }
            } catch (_) {}

            // 2. Recursive Search Fallback if direct path still doesn't exist
            if (!await file.exists()) {
              final fileName = p.basename(filePath);
              try {
                await for (final entity in rootDir.list(recursive: true, followLinks: false)) {
                  if (entity is File && p.basename(entity.path) == fileName) {
                    file = entity;
                    break;
                  }
                }
              } catch (_) {}
            }
          }
        }

        if (!await file.exists()) {
          // If it's a request for cached_media, attempt to find its remote URL and download on-the-fly!
          if (filePath.startsWith('cached_media/') || filePath.contains('/cached_media/')) {
            final fetched = await _tryFetchAndCacheMedia(filePath, dirPath);
            if (fetched != null && await fetched.exists()) {
              file = fetched;
            }
          }
        }

        if (!await file.exists()) {
          Logger.w('[LocalServer] File 404 Not Found: $filePath (searched root: $dirPath)');
          request.response.statusCode = 404;
          await request.response.close();
          return;
        }

        try {
          final ext = p.extension(filePath).toLowerCase();
          final contentType = _mimeType(ext);

          request.response.headers.contentType = ContentType.parse(contentType);
          request.response.headers.add('Access-Control-Allow-Origin', '*');

          // Three tiers:
          // 1. .json (data.json)  → never cached, must always be fresh.
          // 2. cached_media/      → immutable, long-lived. Filenames come from
          //    the backend URL and change when the image changes, so these
          //    are safe to cache hard (this is the offline/speed win).
          // 3. template assets    → short max-age + revalidate. Same filename
          //    can be replaced on a template update, so caching hard here
          //    would serve stale images for days.
          final isVolatile = ext == '.json';
          final isOfflineMedia = filePath.startsWith('cached_media/') ||
              filePath.contains('/cached_media/');

          if (isVolatile) {
            request.response.headers.add('Cache-Control', 'no-cache, no-store, must-revalidate');
            request.response.headers.add('Pragma', 'no-cache');
            request.response.headers.add('Expires', '0');
          } else if (isOfflineMedia) {
            request.response.headers.add('Cache-Control', 'public, max-age=604800, immutable');
            request.response.headers.add('Expires',
                HttpDate.format(DateTime.now().add(const Duration(days: 7))));
          } else {
            request.response.headers.add('Cache-Control', 'public, max-age=60, must-revalidate');
            request.response.headers.add('Expires',
                HttpDate.format(DateTime.now().add(const Duration(seconds: 60))));
          }
          request.response.statusCode = 200;
          await file.openRead().pipe(request.response);
        } catch (e) {
          request.response.statusCode = 500;
          await request.response.close();
        }
      });
    } catch (e) {
      Logger.e('[LocalServer] Failed to start: $e');
      rethrow;
    }
  }

  static Future<void> stop() async {
    _refCount--;
    if (_refCount <= 0 && _server != null) {
      await _server!.close(force: true);
      _server = null;
      _port = null;
      _refCount = 0;
      Logger.i('[LocalServer] Stopped.');
    }
  }

  static String get baseUrl => 'http://127.0.0.1:$_port';

  static Future<File?> _tryFetchAndCacheMedia(String filePath, String dirPath) async {
    try {
      final fileName = p.basename(filePath);
      final targetFile = File(p.join(dirPath, filePath));
      final parentDir = targetFile.parent;
      if (!await parentDir.exists()) {
        await parentDir.create(recursive: true);
      }

      // 1. Look for matching URL in stored tv_login_data
      String? remoteUrl;
      final rawLogin = SharedPrefs.getString(AppConstants.tvLoginDataKey);
      if (rawLogin != null && rawLogin.isNotEmpty && rawLogin.contains(fileName)) {
        try {
          final dynamic decoded = jsonDecode(rawLogin);
          void searchJson(dynamic obj) {
            if (remoteUrl != null) return;
            if (obj is String) {
              if (obj.startsWith('http') && obj.contains(fileName)) {
                remoteUrl = obj;
              }
            } else if (obj is Map) {
              obj.values.forEach(searchJson);
            } else if (obj is List) {
              obj.forEach(searchJson);
            }
          }
          searchJson(decoded);
        } catch (_) {}
      }

      // 2. Common fallback URL paths on server
      final List<String> tryUrls = [];
      final String? foundUrl = remoteUrl;
      if (foundUrl != null) tryUrls.add(foundUrl);
      tryUrls.add('https://app.paxtvlauncher.com/uploads/hotel_sliders/$fileName');
      tryUrls.add('https://app.paxtvlauncher.com/uploads/hotel_images/$fileName');
      tryUrls.add('https://app.paxtvlauncher.com/uploads/hotel_logos/$fileName');

      final client = HttpClient();
      client.connectionTimeout = const Duration(seconds: 5);
      client.badCertificateCallback = (cert, host, port) => true;

      for (final url in tryUrls) {
        try {
          final request = await client.getUrl(Uri.parse(url));
          final response = await request.close();
          if (response.statusCode == 200) {
            final sink = targetFile.openWrite();
            await response.pipe(sink);
            await sink.flush();
            await sink.close();
            Logger.i('[LocalServer] On-the-fly cached media downloaded: $fileName from $url');
            return targetFile;
          }
        } catch (_) {}
      }
    } catch (e) {
      Logger.w('[LocalServer] _tryFetchAndCacheMedia error: $e');
    }
    return null;
  }

  static String _mimeType(String ext) {
    switch (ext) {
      case '.html': return 'text/html; charset=utf-8';
      case '.css': return 'text/css; charset=utf-8';
      case '.js': return 'text/javascript; charset=utf-8';
      case '.json': return 'application/json; charset=utf-8';
      case '.png': return 'image/png';
      case '.jpg':
      case '.jpeg': return 'image/jpeg';
      case '.svg': return 'image/svg+xml';
      case '.webp': return 'image/webp';
      case '.ico': return 'image/x-icon';
      case '.woff': return 'font/woff';
      case '.woff2': return 'font/woff2';
      case '.ttf': return 'font/ttf';
      case '.mp4': return 'video/mp4';
      case '.m4v': return 'video/mp4';
      case '.mkv': return 'video/x-matroska';
      case '.webm': return 'video/webm';
      case '.mov': return 'video/quicktime';
      case '.avi': return 'video/x-msvideo';
      case '.ts': return 'video/mp2t';
      default: return 'application/octet-stream';
    }
  }

  static Future<void> _serveLocalVideo(HttpRequest request) async {
    try {
      final rawName = request.uri.queryParameters['file'] ?? '';
      final fileName = p.basename(rawName);
      if (fileName.isEmpty) {
        request.response.statusCode = 400;
        await request.response.close();
        return;
      }

      var videoFile = File('/sdcard/Android/data/com.paxtv.hospitality.dishtv/files/HotelVideos/$fileName');
      if (!await videoFile.exists()) {
        videoFile = File('/sdcard/HotelVideos/$fileName');
      }
      if (!await videoFile.exists()) {
        request.response.statusCode = 404;
        await request.response.close();
        return;
      }

      final totalLen = await videoFile.length();
      final ext = p.extension(fileName).toLowerCase();
      request.response.headers.contentType = ContentType.parse(_mimeType(ext));
      request.response.headers.add('Access-Control-Allow-Origin', '*');
      request.response.headers.add('Accept-Ranges', 'bytes');

      final rangeHeader = request.headers.value(HttpHeaders.rangeHeader);
      if (rangeHeader != null && rangeHeader.startsWith('bytes=')) {
        final parts = rangeHeader.substring(6).split('-');
        final start = int.tryParse(parts[0]) ?? 0;
        final end = (parts.length > 1 && parts[1].isNotEmpty)
            ? (int.tryParse(parts[1]) ?? (totalLen - 1)).clamp(start, totalLen - 1)
            : (totalLen - 1);
        final chunkLen = end - start + 1;

        request.response.statusCode = HttpStatus.partialContent;
        request.response.headers.contentLength = chunkLen;
        request.response.headers.add('Content-Range', 'bytes $start-$end/$totalLen');
        await videoFile.openRead(start, end + 1).pipe(request.response);
      } else {
        request.response.statusCode = HttpStatus.ok;
        request.response.headers.contentLength = totalLen;
        await videoFile.openRead().pipe(request.response);
      }
    } catch (e) {
      Logger.w('[LocalServer] _serveLocalVideo error: $e');
      try {
        request.response.statusCode = 500;
        await request.response.close();
      } catch (_) {}
    }
  }
}
