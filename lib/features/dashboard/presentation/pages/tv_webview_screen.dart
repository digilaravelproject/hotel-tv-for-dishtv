import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_bloc/flutter_bloc.dart';
import 'package:webview_flutter/webview_flutter.dart';
import 'package:webview_flutter_android/webview_flutter_android.dart';
import '../bloc/webview_bloc.dart';
import '../bloc/webview_event.dart';
import '../bloc/webview_state.dart';
import '../services/tv_js_bridge_service.dart';
import '../widgets/tv_demo_badge.dart';
import '../widgets/tv_exit_demo_dialog.dart';
import '../widgets/screensaver/screensaver_controller.dart';
import '../widgets/screensaver/screensaver_overlay.dart';
import 'package:hotel/core/widget/loading_widget.dart';
import 'package:hotel/core/widget/custom_app_text.dart';
import 'package:hotel/core/utils/logger.dart';
import 'package:hotel/core/services/template/local_template_server.dart';
import 'package:hotel/core/services/storage/shared_prefs.dart';
import 'package:hotel/core/services/storage/token_manger.dart';
import 'package:hotel/core/services/device/device_info_service.dart';
import 'package:hotel/core/services/sync/tv_sync_manager.dart';
import 'package:hotel/core/constants/app_constants.dart';
import 'package:hotel/features/authentication/presentation/pages/tv_login_screen.dart';
import 'package:hotel/core/services/device/accessibility_service.dart';

class TvWebviewScreen extends StatefulWidget {
  final bool clearCache;
  const TvWebviewScreen({Key? key, this.clearCache = false}) : super(key: key);

  @override
  State<TvWebviewScreen> createState() => _TvWebviewScreenState();
}

class _TvWebviewScreenState extends State<TvWebviewScreen>
    with WidgetsBindingObserver {
  WebViewController? _controller;
  final FocusNode _webViewFocusNode = FocusNode();
  final _backChannel = const MethodChannel(
    'com.paxtv.hospitality/back_navigation',
  );

  bool _showBottomUpdating = false;
  double _downloadProgress = 0.0;
  bool _showCenterLoading = false;
  bool _isWebViewLoaded = false;

  late final ScreensaverController _screensaverController;

  bool _isDemoMode = false;
  int _demoDaysLeft = 0;
  bool _isSubScreen = false;
  bool _isExitDialogOpen = false;
  bool _isBackHandling = false;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    _isDemoMode = SharedPrefs.getBool(AppConstants.isDemoModeKey) ?? false;
    _demoDaysLeft = SharedPrefs.getInt(AppConstants.demoDaysLeftKey) ?? 0;

    _screensaverController = ScreensaverController()
      ..initialize(isMediaActiveChecker: _checkIfMediaOrCastActive);

    _setupBackChannel();

    const tvControlChannel = MethodChannel('com.paxtv.hospitality/tv_control');
    tvControlChannel.setMethodCallHandler((call) async {
      if (call.method == 'onTvInputStateChanged') {
        Logger.i(
          '[TvWebviewScreen] TV HDMI Input state changed in realtime. Refreshing inputs in UI...',
        );
        await TvJsBridgeService.notifyTvInputStateChanged(_controller);
      }
    });
    tvControlChannel
        .invokeMethod('setDemoMode', {'enabled': _isDemoMode})
        .catchError((_) => null);

    WidgetsBinding.instance.addPostFrameCallback((_) {
      _initHybridSync();
      // Prompt Home Set Dialog once web template download completes & screen shows ONLY if NOT in Demo Mode
      if (!_isDemoMode) {
        Future.delayed(const Duration(seconds: 1), () {
          if (mounted) {
            AccessibilityService.requestDefaultLauncher();
          }
        });
      }
    });
  }

  void _setupBackChannel() {
    _backChannel.setMethodCallHandler((call) async {
      if (call.method == 'onBackPressed') {
        if (_screensaverController.showScreensaver) {
          _screensaverController.resetInactivityTimer();
          return;
        }
        if (_isExitDialogOpen && mounted) {
          Navigator.of(context, rootNavigator: true).pop();
          _isExitDialogOpen = false;
          return;
        }
        final ctrl = _controller;
        if (ctrl != null) await _handleBackNavigation(ctrl);
      } else if (call.method == 'onHomePressed') {
        if (_screensaverController.showScreensaver) {
          _screensaverController.resetInactivityTimer();
          return;
        }
        if (_isExitDialogOpen && mounted) {
          Navigator.of(context, rootNavigator: true).pop();
          _isExitDialogOpen = false;
        }
        final ctrl = _controller;
        if (ctrl != null) await _handleHomeNavigation(ctrl);
      } else if (call.method == 'onRemoteShortcut') {
        final String type = call.arguments?.toString() ?? '';
        Logger.i('[TvWebviewScreen] Remote shortcut pressed: $type');
        final ctrl = _controller;
        if (ctrl != null) {
          await _handleRemoteShortcut(ctrl, type);
        }
      }
    });
  }

  /// Jab YouTube / Settings se wapas Hotel app pe aate hain tab WebView ko focus milna chahiye
  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    super.didChangeAppLifecycleState(state);

    // If app goes to background / paused while exit dialog is showing:
    // Dismiss the dialog automatically so user doesn't get stuck upon reopening the app.
    if (state == AppLifecycleState.paused ||
        state == AppLifecycleState.inactive ||
        state == AppLifecycleState.hidden) {
      if (_isExitDialogOpen && mounted) {
        Navigator.of(context, rootNavigator: true).pop();
        _isExitDialogOpen = false;
      }
      // Pause inactivity timer completely while external app / ScreenCast / YouTube / Settings is open
      _screensaverController.pauseInactivity();

      // TV standby / screen off hone par video/audio pause karo taaki background awaaz na aaye
      TvJsBridgeService.pauseMedia(_controller);
    }

    if (state == AppLifecycleState.resumed) {
      Logger.i(
        '[TvWebviewScreen] App resumed from external app. Restoring WebView focus...',
      );

      // If exit dialog is somehow still open upon resume, dismiss it cleanly
      if (_isExitDialogOpen && mounted) {
        Navigator.of(context, rootNavigator: true).pop();
        _isExitDialogOpen = false;
      }

      // Screensaver dismiss karo agar show ho raha tha aur fresh inactivity timer start karo
      _screensaverController.resetInactivityTimer();

      // Safe WebView refresh without causing a pitch black reload screen
      TvJsBridgeService.refreshOnResume(_controller);

      // WebView ko focus do taaki back button aur D-pad kaam kare (only if no dialog open)
      Future.delayed(const Duration(milliseconds: 300), () {
        if (mounted && !_isExitDialogOpen) {
          _webViewFocusNode.requestFocus();
          // Back channel handler re-register karo (defensive)
          _setupBackChannel();
        }
      });
    }
  }

  Future<bool> _checkIfMediaOrCastActive() async {
    try {
      // 1. Check Native Android Media & Cast state via method channel
      const tvControlChannel = MethodChannel(
        'com.paxtv.hospitality/tv_control',
      );
      final bool? nativeActive = await tvControlChannel.invokeMethod<bool>(
        'isMediaOrCastActive',
      );
      if (nativeActive == true) return true;

      // 2. Check HTML5 Video / Audio playback in WebView
      return await TvJsBridgeService.isMediaPlayingInWebView(_controller);
    } catch (_) {}
    return false;
  }

  Future<void> _initHybridSync() async {
    final rawLoginData = SharedPrefs.getString(AppConstants.tvLoginDataKey);
    String hotelId = "";
    String deviceId = "";

    if (rawLoginData != null && rawLoginData.isNotEmpty) {
      try {
        final decoded = jsonDecode(rawLoginData);
        final dataMap = decoded['data'] ?? decoded;
        hotelId =
            dataMap['device']?['hotel_id']?.toString() ??
            dataMap['hotel']?['id']?.toString() ??
            "";
        deviceId =
            dataMap['device']?['device_id']?.toString() ??
            dataMap['device']?['deviceId']?.toString() ??
            "";
      } catch (_) {}
    }

    if (deviceId.isEmpty) {
      final info = await DeviceInfoService.getFullDeviceInfo(
        forceRefresh: true,
      );
      deviceId = info['deviceId'] ?? '';
    }

    await TvSyncManager.startHybridSync(
      hotelId: hotelId,
      deviceId: deviceId,
      onDataUpdated: (updateType) async {
        if (!mounted || _controller == null) return;

        if (updateType == 2) {
          Logger.i(
            '[TvWebviewScreen] Template ZIP Updated. Reloading WebView...',
          );
          await _controller?.clearCache();
          try {
            await _controller?.clearLocalStorage();
          } catch (_) {}
          await _controller?.reload();
        } else if (updateType == 1) {
          Logger.i(
            '[TvWebviewScreen] Data Updated. Triggering smooth in-page JS reload...',
          );
          if (mounted && _controller != null) {
            await _controller?.runJavaScript(
              TvJsBridgeService.reloadTemplateScript,
            );
          }
        }
      },
      onUnauthenticated: () async {
        const reason = 'Session expired or device unauthorized (401).';
        Logger.w(
          '[TvWebviewScreen] Token is unauthenticated! Performing automatic logout...',
        );
        Logger.lastExitOrErrorReason = reason;
        await TokenManager.clearToken();
        await SharedPrefs.remove(AppConstants.tvLoginDataKey);
        await SharedPrefs.remove(AppConstants.isDemoModeKey);
        await SharedPrefs.remove(AppConstants.demoExpiresAtKey);
        await SharedPrefs.remove(AppConstants.demoDaysLeftKey);
        await LocalTemplateServer.stop();
        await TvSyncManager.dispose();
        if (mounted) {
          Navigator.of(context).pushAndRemoveUntil(
            MaterialPageRoute(
              builder: (context) => const TvLoginScreen(expiredNotice: reason),
            ),
            (route) => false,
          );
        }
      },
      onDemoExpired: () async {
        const reason = 'Demo trial period has expired on server (403).';
        Logger.lastExitOrErrorReason = reason;
        await _handleDemoExpired(notice: reason);
      },
    );
  }

  Future<void> _handleDemoExpired({String? notice}) async {
    Logger.w(
      '[TvWebviewScreen] Demo trial expired/ended! Performing clean auto-logout...',
    );
    await TokenManager.clearToken();
    await SharedPrefs.remove(AppConstants.tvLoginDataKey);
    await SharedPrefs.remove(AppConstants.isDemoModeKey);
    await SharedPrefs.remove(AppConstants.demoExpiresAtKey);
    await SharedPrefs.remove(AppConstants.demoDaysLeftKey);
    const MethodChannel(
      'com.paxtv.hospitality/tv_control',
    ).invokeMethod('setDemoMode', {'enabled': false}).catchError((_) => null);
    await LocalTemplateServer.stop();
    await TvSyncManager.dispose();
    if (mounted) {
      Navigator.of(context).pushAndRemoveUntil(
        MaterialPageRoute(
          builder: (context) => TvLoginScreen(expiredNotice: notice),
        ),
        (route) => false,
      );
    }
  }

  Future<void> _exitToTvLauncher() async {
    try {
      const platform = MethodChannel('com.paxtv.hospitality/tv_control');
      await platform.invokeMethod('exitToTvHome');
    } catch (e) {
      Logger.w(
        '[HomeNavigation] exitToTvHome failed, falling back to SystemNavigator.pop(): $e',
      );
      SystemNavigator.pop();
    }
  }

  void _showExitDemoDialog() {
    if (_isExitDialogOpen) return;
    _isExitDialogOpen = true;

    TvExitDemoDialog.show(
      context,
      onConfirm: () async {
        await _handleDemoExpired(notice: 'Exited Demo Mode successfully.');
      },
    ).then((_) {
      _isExitDialogOpen = false;
      if (mounted) {
        Future.delayed(const Duration(milliseconds: 100), () {
          if (mounted && !_isExitDialogOpen) {
            _webViewFocusNode.requestFocus();
          }
        });
      }
    });
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    _screensaverController.dispose();
    TvSyncManager.dispose();
    _backChannel.setMethodCallHandler(null);
    _webViewFocusNode.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return BlocProvider<WebViewBloc>(
      create: (context) {
        final bloc = WebViewBloc();
        bloc.onViewChanged = (view) {
          if (mounted) {
            setState(() {
              _isSubScreen = (view != 'home');
            });
          }
        };
        bloc.onPageStarted = () {
          if (mounted) {
            setState(() {
              _isWebViewLoaded = false;
            });
          }
        };
        bloc.onPageFinished = () {
          if (mounted) {
            setState(() {
              _isWebViewLoaded = true;
              _showCenterLoading = false;
            });
            TvJsBridgeService.injectPageFinishedScripts(_controller);
          }
        };
        return bloc..add(InitializeWebView(clearCache: widget.clearCache));
      },
      child: PopScope(
        canPop: false,
        onPopInvokedWithResult: (didPop, result) async {
          if (didPop) return;
          final ctrl = _controller;
          if (ctrl != null) {
            await _handleBackNavigation(ctrl);
          }
        },
        child: Scaffold(
          backgroundColor: Colors.black,
          body: BlocConsumer<WebViewBloc, WebViewState>(
            listener: (context, state) {
              if (state is WebViewReady) {
                _webViewFocusNode.requestFocus();
              }
            },
            builder: (context, state) {
              if (state is WebViewDownloading) {
                return _buildDownloading(state.message);
              }
              if (state is WebViewError) {
                return _buildError(context, state.message);
              }
              if (state is WebViewReady) {
                return _buildWebView(state.controller);
              }
              return const Center(
                child: LoadingWidget(
                  type: LoadingType.tvScreen,
                  subtitle: 'Loading Hotel TV...',
                ),
              );
            },
          ),
        ),
      ),
    );
  }

  Future<void> _handleBackNavigation(WebViewController controller) async {
    Logger.i(
      '[BackNavigation] onBackPressed triggered (isDemoMode=$_isDemoMode)',
    );
    if (_isExitDialogOpen) {
      if (mounted) {
        Navigator.of(context, rootNavigator: true).pop();
        _isExitDialogOpen = false;
      }
      return;
    }
    if (_isBackHandling) {
      Logger.i('[BackNavigation] Already handling back, ignoring');
      return;
    }
    _isBackHandling = true;
    try {
      // 1. Check if JavaScript can navigate back within sub-view, sub-menu, or active overlay
      final bool jsHandled = await TvJsBridgeService.handleJsBackNavigation(
        controller,
      );
      if (jsHandled) {
        Logger.i(
          '[BackNavigation] Successfully handled back within JS subview/menu',
        );
        return;
      }

      // 2. Fallback to browser history if not on root URL
      try {
        final canGoBack = await controller.canGoBack();
        if (canGoBack) {
          final currentUrl = await controller.currentUrl() ?? '';
          final uri = Uri.tryParse(currentUrl);
          final path = uri?.path ?? '';
          if (path != '/' && path != '/index.html') {
            await controller.goBack();
            return;
          }
        }
      } catch (_) {}

      // 3. User is at Home!
      if (_isDemoMode) {
        Logger.i(
          '[BackNavigation] At Home in Demo Mode -> Showing Exit Demo Dialog',
        );
        _showExitDemoDialog();
      } else {
        Logger.i(
          '[BackNavigation] On home page in Kiosk mode -> Ignoring back press to stay in hotel app',
        );
      }
    } catch (e) {
      Logger.e('[BackNavigation] Error in back navigation: $e');
    } finally {
      _isBackHandling = false;
    }
  }

  Future<void> _handleHomeNavigation(WebViewController controller) async {
    Logger.i(
      '[HomeNavigation] onHomePressed triggered (isDemoMode=$_isDemoMode)',
    );
    if (_isExitDialogOpen && mounted) {
      Navigator.of(context, rootNavigator: true).pop();
      _isExitDialogOpen = false;
    }
    try {
      // 1. Check if we are currently at home view or in a sub-view
      final bool isAtHome = await TvJsBridgeService.handleJsHomeNavigation(
        controller,
      );
      if (!isAtHome) {
        Logger.i(
          '[HomeNavigation] Sub-view was open; returned to TV App Home screen',
        );
        return;
      }

      // 2. Already at Home screen
      if (_isDemoMode) {
        Logger.i(
          '[HomeNavigation] Already at Home in Demo Mode -> Exiting to Android TV Home Launcher',
        );
        await _exitToTvLauncher();
      } else {
        Logger.i(
          '[HomeNavigation] At Home in Kiosk Mode -> Staying on Hotel App Home',
        );
      }
    } catch (e) {
      Logger.e('[HomeNavigation] Error in home navigation: $e');
    }
  }

  Future<void> _handleRemoteShortcut(
    WebViewController controller,
    String type,
  ) async {
    Logger.i('[TvWebviewScreen] Handling remote shortcut: $type');
    if (_screensaverController.showScreensaver) {
      _screensaverController.resetInactivityTimer();
    }
    if (_isExitDialogOpen && mounted) {
      Navigator.of(context, rootNavigator: true).pop();
      _isExitDialogOpen = false;
    }

    switch (type) {
      case 'settings':
        Logger.i('[TvWebviewScreen] Opening theme Settings (PIN Auth)...');
        await TvJsBridgeService.openThemeSettings(controller);
        break;

      case 'apps':
        Logger.i('[TvWebviewScreen] Opening theme Applications...');
        await TvJsBridgeService.openThemeApplications(controller);
        break;

      case 'guide':
        Logger.i('[TvWebviewScreen] Triggering Live TV / Dish TV...');
        final bool triggered = await TvJsBridgeService.triggerThemeLiveTv(
          controller,
        );
        if (!triggered) {
          try {
            const platform = MethodChannel('com.paxtv.hospitality/tv_control');
            await platform.invokeMethod('launchIptv');
          } catch (_) {}
        }
        break;

      case 'home':
        await _handleHomeNavigation(controller);
        break;

      default:
        break;
    }
  }

  Widget _buildPlatformWebViewWidget(WebViewController controller) {
    if (!kIsWeb &&
        Platform.isAndroid &&
        controller.platform is AndroidWebViewController) {
      return WebViewWidget.fromPlatformCreationParams(
        params: AndroidWebViewWidgetCreationParams(
          controller: controller.platform,
          displayWithHybridComposition: true,
        ),
      );
    }
    return WebViewWidget(controller: controller);
  }

  Widget _buildWebView(WebViewController controller) {
    _controller = controller;
    return Focus(
      focusNode: _webViewFocusNode,
      autofocus: true,
      onKeyEvent: (node, event) {
        if (_isExitDialogOpen) {
          return KeyEventResult.ignored;
        }
        if (event is KeyDownEvent || event is KeyRepeatEvent) {
          final wasScreensaverActive = _screensaverController
              .handleUserActivity();
          if (wasScreensaverActive) {
            return KeyEventResult.handled;
          }

          final key = event.logicalKey;
          final physicalKey = event.physicalKey;
          final int keyId = key.keyId;

          // Universal Remote D-Pad / Key Identifiers
          int? targetKeyCode;
          String? targetKeyName;

          // 1. LEFT Keys (TV Remote D-Pad Left, USB Mouse Wheel Left, Gamepad DPAD_LEFT, Numpad 4)
          if (key == LogicalKeyboardKey.arrowLeft ||
              keyId == 0x00070050 ||
              keyId == 0x00010004 ||
              physicalKey.usbHidUsage == 0x00070050) {
            targetKeyCode = 37;
            targetKeyName = 'ArrowLeft';
          }
          // 2. RIGHT Keys (TV Remote D-Pad Right, Gamepad DPAD_RIGHT, Numpad 6)
          else if (key == LogicalKeyboardKey.arrowRight ||
              keyId == 0x0007004f ||
              keyId == 0x00010003 ||
              physicalKey.usbHidUsage == 0x0007004f) {
            targetKeyCode = 39;
            targetKeyName = 'ArrowRight';
          }
          // 3. UP Keys (TV Remote D-Pad Up, Gamepad DPAD_UP, Channel Up, Numpad 8)
          else if (key == LogicalKeyboardKey.arrowUp ||
              key == LogicalKeyboardKey.channelUp ||
              keyId == 0x00070052 ||
              keyId == 0x00010001 ||
              physicalKey.usbHidUsage == 0x00070052) {
            targetKeyCode = 38;
            targetKeyName = 'ArrowUp';
          }
          // 4. DOWN Keys (TV Remote D-Pad Down, Gamepad DPAD_DOWN, Channel Down, Numpad 2)
          else if (key == LogicalKeyboardKey.arrowDown ||
              key == LogicalKeyboardKey.channelDown ||
              keyId == 0x00070051 ||
              keyId == 0x00010002 ||
              physicalKey.usbHidUsage == 0x00070051) {
            targetKeyCode = 40;
            targetKeyName = 'ArrowDown';
          }
          // 5. SELECT / ENTER / OK Keys (Center OK button, Gamepad A, Enter, Numpad Enter, Space)
          else if (key == LogicalKeyboardKey.enter ||
              key == LogicalKeyboardKey.select ||
              key == LogicalKeyboardKey.space ||
              key == LogicalKeyboardKey.gameButtonA ||
              keyId == 0x00070028 ||
              keyId == 0x00070058) {
            targetKeyCode = 13;
            targetKeyName = 'Enter';
          }
          // 6. BACK / ESCAPE / RETURN Keys
          else if (key == LogicalKeyboardKey.goBack ||
              key == LogicalKeyboardKey.escape ||
              key == LogicalKeyboardKey.backspace ||
              keyId == 0x00070029) {
            _handleBackNavigation(controller);
            return KeyEventResult.handled;
          }
          // 7. HOME Key (External Keyboard / USB Remote Home)
          else if (key == LogicalKeyboardKey.home) {
            _handleHomeNavigation(controller);
            return KeyEventResult.handled;
          }
          // 8. Settings Button
          else if (key == LogicalKeyboardKey.settings || keyId == 0x000c0096) {
            _handleRemoteShortcut(controller, 'settings');
            return KeyEventResult.handled;
          }
          // 9. TV Guide / Channels Button
          else if (key == LogicalKeyboardKey.guide ||
              key == LogicalKeyboardKey.tvData ||
              keyId == 0x000c008d) {
            _handleRemoteShortcut(controller, 'guide');
            return KeyEventResult.handled;
          }
          // 10. All Apps / App Switcher Button
          else if (key == LogicalKeyboardKey.appSwitch) {
            _handleRemoteShortcut(controller, 'apps');
            return KeyEventResult.handled;
          }
          // 11. NUMERIC DIGITS 0-9 (Direct Channel / Number Input)
          else if (keyId >= LogicalKeyboardKey.digit0.keyId &&
              keyId <= LogicalKeyboardKey.digit9.keyId) {
            final digit = key.keyLabel;
            TvJsBridgeService.injectNumberKey(controller, digit);
            return KeyEventResult.handled;
          }

          // Inject Universal Normalized Key Event into JavaScript Runtime
          if (targetKeyCode != null && targetKeyName != null) {
            TvJsBridgeService.injectRemoteKeyEvent(
              controller,
              targetKeyName,
              targetKeyCode,
            );
            return KeyEventResult.handled;
          }
        }
        return KeyEventResult.ignored;
      },
      child: Stack(
        children: [
          _buildPlatformWebViewWidget(controller),

          // Dynamic Demo Mode Badge
          // - On Home screen: Positioned at top: 88, right: 32 (cleanly below Room & City so background text is 100% visible)
          // - On Sub-screens: Positioned at top: 20, right: 32 (above modal cards in top-right corner)
          AnimatedBuilder(
            animation: _screensaverController,
            builder: (context, _) {
              if (!_isDemoMode ||
                  !_isWebViewLoaded ||
                  _showCenterLoading ||
                  _screensaverController.showScreensaver) {
                return const SizedBox.shrink();
              }
              return AnimatedPositioned(
                duration: const Duration(milliseconds: 300),
                curve: Curves.easeInOut,
                top: _isSubScreen ? 20 : 88,
                right: 32,
                child: TvDemoBadge(
                  isVisible: _isWebViewLoaded,
                  demoDaysLeft: _demoDaysLeft,
                ),
              );
            },
          ),

          // Bottom Updating Banner
          if (_showBottomUpdating)
            Positioned(
              left: 20,
              right: 20,
              bottom: 20,
              child: Container(
                padding: const EdgeInsets.symmetric(
                  horizontal: 24,
                  vertical: 16,
                ),
                decoration: BoxDecoration(
                  color: Colors.black.withOpacity(0.85),
                  borderRadius: BorderRadius.circular(12),
                  border: Border.all(
                    color: const Color(0xFFb38a2d),
                    width: 1.5,
                  ),
                  boxShadow: [
                    BoxShadow(
                      color: Colors.black.withOpacity(0.5),
                      blurRadius: 10,
                      offset: const Offset(0, 5),
                    ),
                  ],
                ),
                child: Row(
                  children: [
                    const SizedBox(
                      width: 24,
                      height: 24,
                      child: CircularProgressIndicator(
                        strokeWidth: 2.5,
                        valueColor: AlwaysStoppedAnimation<Color>(
                          Color(0xFFb38a2d),
                        ),
                      ),
                    ),
                    const SizedBox(width: 16),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          const Text(
                            'Updating...',
                            style: TextStyle(
                              color: Colors.white,
                              fontSize: 16,
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                          const SizedBox(height: 8),
                          LinearProgressIndicator(
                            value: _downloadProgress,
                            backgroundColor: Colors.white24,
                            valueColor: const AlwaysStoppedAnimation<Color>(
                              Color(0xFFb38a2d),
                            ),
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(width: 16),
                    Text(
                      '${(_downloadProgress * 100).toStringAsFixed(0)}%',
                      style: const TextStyle(
                        color: Color(0xFFb38a2d),
                        fontSize: 16,
                        fontWeight: FontWeight.bold,
                      ),
                    ),
                  ],
                ),
              ),
            ),

          // Center Loading Overlay
          if (_showCenterLoading)
            Container(
              color: Colors.black.withOpacity(0.75),
              child: Center(
                child: Container(
                  padding: const EdgeInsets.all(32),
                  decoration: BoxDecoration(
                    color: const Color(0xFF1a1a2e).withOpacity(0.95),
                    borderRadius: BorderRadius.circular(16),
                    border: Border.all(
                      color: const Color(0xFFb38a2d),
                      width: 2,
                    ),
                    boxShadow: [
                      BoxShadow(
                        color: const Color(0xFFb38a2d).withOpacity(0.2),
                        blurRadius: 20,
                        spreadRadius: 2,
                      ),
                    ],
                  ),
                  child: const Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      CircularProgressIndicator(
                        valueColor: AlwaysStoppedAnimation<Color>(
                          Color(0xFFb38a2d),
                        ),
                      ),
                      SizedBox(height: 24),
                      Text(
                        'Applying Updates...',
                        style: TextStyle(
                          color: Colors.white,
                          fontSize: 18,
                          fontWeight: FontWeight.bold,
                          letterSpacing: 1.2,
                        ),
                      ),
                      SizedBox(height: 8),
                      Text(
                        'Please wait, refreshing template.',
                        style: TextStyle(color: Colors.white60, fontSize: 14),
                      ),
                    ],
                  ),
                ),
              ),
            ),

          // Inactivity Ambient Lockscreen / Screensaver Overlay (Slide Up Animation)
          ScreensaverOverlay(controller: _screensaverController),
        ],
      ),
    );
  }

  Widget _buildDownloading(String message) {
    return LoadingWidget(type: LoadingType.tvScreen, subtitle: message);
  }

  Widget _buildError(BuildContext context, String errorMessage) {
    return Center(
      child: Padding(
        padding: const EdgeInsets.all(24.0),
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            const Icon(Icons.error_outline, color: Colors.redAccent, size: 48),
            const SizedBox(height: 16),
            const CustomAppText(
              'Failed to Load Dashboard',
              color: Colors.white,
              fontSize: 20,
              fontWeight: FontWeight.bold,
            ),
            const SizedBox(height: 8),
            CustomAppText(
              errorMessage,
              color: Colors.white60,
              fontSize: 13,
              height: 1.4,
            ),
            const SizedBox(height: 24),
            ElevatedButton.icon(
              style: ElevatedButton.styleFrom(
                backgroundColor: const Color(0xFF6366F1),
                foregroundColor: Colors.white,
                padding: const EdgeInsets.symmetric(
                  horizontal: 20,
                  vertical: 12,
                ),
                shape: RoundedRectangleBorder(
                  borderRadius: BorderRadius.circular(8),
                ),
              ),
              onPressed: () {
                context.read<WebViewBloc>().add(RetryWebViewLoad());
              },
              icon: const Icon(Icons.refresh),
              label: const Text('Retry Load'),
            ),
          ],
        ),
      ),
    );
  }
}
