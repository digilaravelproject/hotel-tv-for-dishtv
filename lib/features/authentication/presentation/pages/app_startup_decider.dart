import 'dart:io';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import '../../../../core/constants/app_constants.dart';
import '../../../../core/utils/logger.dart';
import '../../../../core/services/storage/shared_prefs.dart';
import '../../../../core/services/storage/token_manger.dart';
import '../../../../core/services/template/template_manager_service.dart';
import '../../../../core/services/device/device_info_service.dart';
import '../../../../core/widget/loading_widget.dart';
import '../../../dashboard/presentation/pages/tv_webview_screen.dart';
import 'tv_login_screen.dart';
import '../../../../core/services/device/accessibility_service.dart';
import 'device_setup_prompt_screen.dart';

class AppStartupDecider extends StatefulWidget {
  const AppStartupDecider({Key? key}) : super(key: key);

  @override
  State<AppStartupDecider> createState() => _AppStartupDeciderState();
}

class _AppStartupDeciderState extends State<AppStartupDecider> with WidgetsBindingObserver {
  String _statusMessage = 'Initializing Hotel TV...';
  bool _needsDeviceSetup = false;
  static const _channel = MethodChannel('com.paxtv.hospitality/tv_control');

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _decideStartupFlow();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      _decideStartupFlow();
    }
  }

  Future<void> _decideStartupFlow() async {
    try {
      final token = await TokenManager.getToken();
      final hasLoginData = SharedPrefs.containsKey(AppConstants.tvLoginDataKey);

      // 1. Fresh Install / Logged Out: NEVER ask for any permissions. Go straight to login screen!
      if (token.isEmpty || !hasLoginData) {
        _navigateToLogin();
        return;
      }

      // 2. User IS logged in: Check if Demo Mode or Paid Mode
      final bool isDemo = SharedPrefs.getBool(AppConstants.isDemoModeKey) ?? false;
      if (isDemo) {
        // STRICT RULE: Skip setup in Demo Mode
        await _proceedToTemplateFlow();
        return;
      }

      // 3. Paid Mode: Check USB Debugging and perform silent background setup via ADB
      if (!kIsWeb && Platform.isAndroid) {
        final bool isSetupSkipped = SharedPrefs.getBool('device_setup_skipped') ?? false;
        if (!isSetupSkipped) {
          final bool isUsbDebugOn = await _channel.invokeMethod<bool>('isUsbDebuggingEnabled') ?? false;
          if (isUsbDebugOn) {
            // Already enabled: Auto-configure background accessibility and launcher via local ADB
            if (mounted) {
              setState(() {
                _statusMessage = 'Optimizing TV system setup...';
                _needsDeviceSetup = false;
              });
            }
            try {
              await _channel.invokeMethod('autoConfigureSystemViaAdb');
            } catch (_) {}
          } else {
            // Show new clean setup prompt (replacing old step 2 screens)
            if (mounted) {
              setState(() {
                _needsDeviceSetup = true;
              });
            }
            return;
          }
        }
      }

      // 4. Permissions verified/granted -> proceed to template download / webview
      await _proceedToTemplateFlow();
    } catch (_) {
      _navigateToLogin();
    }
  }

  Future<void> _proceedToTemplateFlow() async {
    try {
      bool isDownloaded = await TemplateManagerService.isTemplateDownloaded();
      if (!isDownloaded) {
        // Try up to 3 times with backoff (gives TV Wi-Fi time to connect on boot / fresh launch)
        for (int attempt = 1; attempt <= 3; attempt++) {
          if (!mounted) return;
          setState(() {
            _statusMessage = attempt == 1
                ? 'Downloading template...'
                : 'Connecting & downloading template (Attempt $attempt/3)...';
          });

          await TemplateManagerService.downloadTemplateFromSavedData(
            onProgress: (progress) {
              if (!mounted) return;
              setState(() {
                _statusMessage =
                    'Installing: ${(progress * 100).toStringAsFixed(0)}%';
              });
            },
          );

          isDownloaded = await TemplateManagerService.isTemplateDownloaded();
          if (isDownloaded) break;

          if (attempt < 3) {
            await Future.delayed(const Duration(seconds: 2));
          }
        }
      }

      if (isDownloaded) {
        _applyTvDeviceName();
        _navigateToWebview();
      } else {
        const errorMsg = 'Template install error: index.html not found after download.';
        Logger.e('[AppStartupDecider] $errorMsg');
        _navigateToLogin(notice: errorMsg);
      }
    } catch (e) {
      final errorMsg = 'Startup error: $e';
      Logger.e('[AppStartupDecider] $errorMsg');
      _navigateToLogin(notice: errorMsg);
    }
  }

  /// Android device name set karta hai jo mobile cast list mein dikhta hai
  void _applyTvDeviceName() {
    final tvDisplayName = SharedPrefs.getString('tv_display_name') ?? '';
    final lastRenamed = SharedPrefs.getString('last_renamed_device_name') ?? '';
    if (tvDisplayName.isNotEmpty && tvDisplayName != lastRenamed) {
      DeviceInfoService.setDeviceName(tvDisplayName);
      SharedPrefs.setString('last_renamed_device_name', tvDisplayName);
    }
  }

  void _navigateToWebview() {
    if (!mounted) return;
    Navigator.pushReplacement(
      context,
      MaterialPageRoute(builder: (_) => const TvWebviewScreen()),
    );
  }

  void _navigateToLogin({String? notice}) {
    if (!mounted) return;
    Navigator.pushReplacement(
      context,
      MaterialPageRoute(builder: (_) => TvLoginScreen(expiredNotice: notice)),
    );
  }

  @override
  Widget build(BuildContext context) {
    if (_needsDeviceSetup) {
      return DeviceSetupPromptScreen(
        onOpenSettings: () async {
          try {
            await _channel.invokeMethod('openDeveloperOptions');
          } catch (_) {
            try {
              await _channel.invokeMethod('openSettings');
            } catch (_) {}
          }
        },
        onSkip: () async {
          await SharedPrefs.setBool('device_setup_skipped', true);
          if (mounted) {
            setState(() {
              _needsDeviceSetup = false;
            });
            _decideStartupFlow();
          }
        },
      );
    }

    return Scaffold(
      body: LoadingWidget(
        type: LoadingType.tvScreen,
        subtitle: _statusMessage,
      ),
    );
  }
}
