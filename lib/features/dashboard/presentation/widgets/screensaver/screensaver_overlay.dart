import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:hotel/core/constants/app_constants.dart';
import 'package:hotel/core/services/storage/shared_prefs.dart';
import 'package:hotel/core/widget/custom_image_widget.dart';
import 'screensaver_controller.dart';
import 'screensaver_wallpaper_rotator.dart';

/// Ambient Screensaver Overlay with dynamic wallpaper rotation, hotel branding,
/// live weather temperature, calibrated time, and touch/remote dismissal.
class ScreensaverOverlay extends StatelessWidget {
  final ScreensaverController controller;

  const ScreensaverOverlay({Key? key, required this.controller})
    : super(key: key);

  @override
  Widget build(BuildContext context) {
    return AnimatedBuilder(
      animation: controller,
      builder: (context, child) {
        final screenHeight = MediaQuery.of(context).size.height;
        return AnimatedPositioned(
          duration: const Duration(milliseconds: 500),
          curve: Curves.easeInOutCubic,
          top: controller.showScreensaver ? 0 : -screenHeight - 50,
          left: 0,
          right: 0,
          bottom: controller.showScreensaver ? 0 : screenHeight + 50,
          child: GestureDetector(
            onTap: controller.resetInactivityTimer,
            child: Container(
              width: double.infinity,
              height: double.infinity,
              color: Colors.black,
              child: Stack(
                fit: StackFit.expand,
                children: [
                  // Wallpapers Rotator matching main screen template background
                  ScreensaverWallpaperRotator(
                    files: controller.dynamicAmenitiesFiles,
                    urls: controller.dynamicAmenitiesUrls,
                    bgIndex: controller.screensaverBgIndex,
                    localBgFilePath: controller.localBgFilePath,
                  ),

                  // Ambient Gradient Overlay
                  Container(
                    decoration: BoxDecoration(
                      gradient: LinearGradient(
                        begin: Alignment.topCenter,
                        end: Alignment.bottomCenter,
                        colors: [
                          Colors.black.withOpacity(0.4),
                          Colors.transparent,
                          Colors.black.withOpacity(0.8),
                        ],
                      ),
                    ),
                  ),

                  // Top-Left Hotel Logo / Dynamic Greeting Overlay
                  Positioned(
                    top: 48,
                    left: 48,
                    child: Row(
                      children: [
                        _buildLogoWidget(),
                        const SizedBox(width: 16),
                        Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              _getHotelName(),
                              style: const TextStyle(
                                color: Color(0xFFb38a2d),
                                fontSize: 18,
                                fontWeight: FontWeight.bold,
                                letterSpacing: 2,
                              ),
                            ),
                            Text(
                              _getGreeting(),
                              style: const TextStyle(
                                color: Colors.white70,
                                fontSize: 14,
                              ),
                            ),
                          ],
                        ),
                      ],
                    ),
                  ),

                  // Bottom-Right Clock & Ambient Meta Info
                  Positioned(
                    right: 48,
                    bottom: 48,
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.end,
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Row(
                          mainAxisSize: MainAxisSize.min,
                          crossAxisAlignment: CrossAxisAlignment.baseline,
                          textBaseline: TextBaseline.alphabetic,
                          children: [
                            Text(
                              '${_getTempOnly()} ',
                              style: const TextStyle(
                                color: Colors.white,
                                fontSize: 32,
                                fontWeight: FontWeight.w300,
                              ),
                            ),
                            const Icon(
                              Icons.water_drop,
                              color: Colors.cyanAccent,
                              size: 24,
                            ),
                            const SizedBox(width: 24),
                            Text(
                              controller.screensaverTimeStr,
                              style: const TextStyle(
                                color: Colors.white,
                                fontSize: 72,
                                fontWeight: FontWeight.w200,
                                letterSpacing: 2,
                                shadows: [
                                  Shadow(
                                    color: Colors.black54,
                                    blurRadius: 12,
                                    offset: Offset(0, 4),
                                  ),
                                ],
                              ),
                            ),
                          ],
                        ),
                        const SizedBox(height: 16),
                        Container(
                          padding: const EdgeInsets.symmetric(
                            horizontal: 20,
                            vertical: 10,
                          ),
                          decoration: BoxDecoration(
                            color: Colors.black.withOpacity(0.55),
                            borderRadius: BorderRadius.circular(24),
                            border: Border.all(
                              color: Colors.white.withOpacity(0.25),
                              width: 1,
                            ),
                          ),
                          child: const Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Icon(
                                Icons.touch_app_outlined,
                                color: Color(0xFFb38a2d),
                                size: 18,
                              ),
                              SizedBox(width: 8),
                              Text(
                                'Press any key to continue',
                                style: TextStyle(
                                  color: Colors.white,
                                  fontSize: 14,
                                  fontWeight: FontWeight.w500,
                                  letterSpacing: 0.5,
                                ),
                              ),
                            ],
                          ),
                        ),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ),
        );
      },
    );
  }

  Widget _buildLogoWidget() {
    Widget imageChild;
    try {
      final rawData = SharedPrefs.getString(AppConstants.tvLoginDataKey);
      if (rawData != null && rawData.isNotEmpty) {
        final decoded = jsonDecode(rawData);
        final dataMap = decoded['data'] ?? decoded;
        final hotelMap = dataMap['hotel'] is Map
            ? dataMap['hotel'] as Map
            : null;
        final mediaMap = hotelMap?['media'] is Map
            ? hotelMap!['media'] as Map
            : null;
        final logo =
            mediaMap?['logo_image'] ??
            hotelMap?['logo'] ??
            hotelMap?['logo_url'] ??
            dataMap['hotel_logo'];
        if (logo != null && logo.toString().isNotEmpty) {
          final logoStr = logo.toString();
          if (logoStr.startsWith('http')) {
            imageChild = CustomImageWidget(
              imagePath: logoStr,
              width: 52,
              height: 52,
              fit: BoxFit.contain,
              placeHolder: 'assets/logo.png',
            );
          } else {
            imageChild = Image.asset(
              'assets/logo.png',
              width: 52,
              height: 52,
              fit: BoxFit.contain,
            );
          }
        } else {
          imageChild = Image.asset(
            'assets/logo.png',
            width: 52,
            height: 52,
            fit: BoxFit.contain,
          );
        }
      } else {
        imageChild = Image.asset(
          'assets/logo.png',
          width: 52,
          height: 52,
          fit: BoxFit.contain,
        );
      }
    } catch (_) {
      imageChild = Image.asset(
        'assets/logo.png',
        width: 52,
        height: 52,
        fit: BoxFit.contain,
        errorBuilder: (_, __, ___) => const Icon(
          Icons.hotel_outlined,
          color: Color(0xFFb38a2d),
          size: 30,
        ),
      );
    }

    return Container(
      width: 52,
      height: 52,
      decoration: BoxDecoration(
        shape: BoxShape.circle,
        color: Colors.white,
        border: Border.all(color: const Color(0xFFb38a2d), width: 2.5),
        boxShadow: [
          BoxShadow(
            color: Colors.black.withOpacity(0.5),
            blurRadius: 10,
            spreadRadius: 1,
          ),
        ],
      ),
      child: ClipOval(
        child: Padding(padding: const EdgeInsets.all(3.0), child: imageChild),
      ),
    );
  }

  String _getHotelName() {
    try {
      final rawData = SharedPrefs.getString(AppConstants.tvLoginDataKey);
      if (rawData != null && rawData.isNotEmpty) {
        final decoded = jsonDecode(rawData);
        final dataMap = decoded['data'] ?? decoded;
        final name =
            dataMap['hotel']?['name'] ??
            dataMap['hotel_name'] ??
            dataMap['device']?['hotel_name'] ??
            dataMap['hotel']?['hotel_name'];
        if (name != null && name.toString().trim().isNotEmpty) {
          return name.toString().toUpperCase();
        }
      }
    } catch (_) {}
    return 'PAX HOSPITALITY';
  }

  String _getGreeting() {
    final hour = DateTime.now().hour;
    String timeOfDay = 'Good Afternoon';
    if (hour >= 5 && hour < 12) {
      timeOfDay = 'Good Morning';
    } else if (hour >= 12 && hour < 17) {
      timeOfDay = 'Good Afternoon';
    } else if (hour >= 17 && hour < 22) {
      timeOfDay = 'Good Evening';
    } else {
      timeOfDay = 'Good Night';
    }

    try {
      final rawData = SharedPrefs.getString(AppConstants.tvLoginDataKey);
      if (rawData != null && rawData.isNotEmpty) {
        final decoded = jsonDecode(rawData);
        final dataMap = decoded['data'] ?? decoded;
        final guest =
            dataMap['guest_name'] ?? dataMap['guest']?['name'] ?? 'Guest';
        return '$timeOfDay, $guest';
      }
    } catch (_) {}
    return '$timeOfDay, Guest';
  }

  String _getTempOnly() {
    try {
      final rawData = SharedPrefs.getString(AppConstants.tvLoginDataKey);
      if (rawData != null && rawData.isNotEmpty) {
        final decoded = jsonDecode(rawData);
        final dataMap = decoded['data'] ?? decoded;
        final weather =
            dataMap['weather'] ??
            dataMap['hotel']?['weather'] ??
            dataMap['device']?['weather'];
        if (weather is Map) {
          final tempC =
              weather['temp_c'] ??
              weather['temp'] ??
              weather['temperature'] ??
              weather['celsius'];
          if (tempC != null && tempC.toString().trim().isNotEmpty) {
            final clean = tempC
                .toString()
                .replaceAll('°C', '')
                .replaceAll('°', '')
                .trim();
            return '$clean°';
          }
        } else if (weather != null && weather.toString().trim().isNotEmpty) {
          final match = RegExp(
            r'(\d+)\s*°?\s*C?',
          ).firstMatch(weather.toString());
          if (match != null) {
            return '${match.group(1)}°';
          }
        }
      }
    } catch (_) {}
    return '29°';
  }
}
