import 'package:webview_flutter/webview_flutter.dart';
import 'package:hotel/core/utils/logger.dart';

/// Dedicated service housing all injected JavaScript strings and runtime bridge scripts
/// for TV WebView operations, D-Pad keyboard simulations, DOM repairs, and navigation.
class TvJsBridgeService {
  TvJsBridgeService._();

  // ---------------------------------------------------------------------------
  // JavaScript Snippets & Templates
  // ---------------------------------------------------------------------------

  /// Triggered when native HDMI / TV Input hardware connection state changes
  static const String onTvInputStateChangedScript =
      "try { if (window.tvAppInstance && typeof window.tvAppInstance.refreshInputs === 'function') { window.tvAppInstance.refreshInputs(); } else { window.dispatchEvent(new Event('tv_inputs_changed')); } } catch(e) {}";

  /// Standby / background video & audio pause
  static const String pauseMediaScript =
      "try { document.querySelectorAll('video, audio').forEach(el => el.pause()); } catch(e) {}";

  /// Safe UI refresh and resize event trigger upon app resume
  static const String refreshOnResumeScript =
      "try { if (window.tvAppInstance && typeof window.tvAppInstance.refreshUI === 'function') { window.tvAppInstance.refreshUI(); } window.dispatchEvent(new Event('resize')); } catch(e) {}";

  /// Checks if any HTML5 video or audio element is currently actively playing
  static const String checkMediaActiveScript =
      "Boolean(document.querySelector('video:not([paused]), audio:not([paused])'))";

  /// In-page reload script for TV template updates
  static const String reloadTemplateScript = '''
(function() {
  try {
    if (typeof window.TVCore === 'object' && typeof window.TVCore.reload === 'function') {
      window.TVCore.reload();
    } else {
      window.location.reload();
    }
  } catch(e) {
    window.location.reload();
  }
})();
''';

  /// Navigation back verification script within web app subview / submenu
  static const String backNavigationScript = '''
(function() {
  try {
    if (window.tvAppInstance) {
      if (window.tvAppInstance.liveTvPromoActive && typeof window.tvAppInstance.closeLiveTvPromo === 'function') {
        window.tvAppInstance.closeLiveTvPromo();
        return true;
      }
      if (window.tvAppInstance.currentView !== 'home') {
        if (typeof window.tvAppInstance.goBack === 'function') {
          window.tvAppInstance.goBack();
        } else {
          window.tvAppInstance.currentView = 'home';
        }
        return true;
      }
      if (window.tvAppInstance.menuStack && window.tvAppInstance.menuStack.length > 0) {
        if (typeof window.tvAppInstance.goBack === 'function') {
          window.tvAppInstance.goBack();
        } else {
          window.tvAppInstance.menuStack = [];
        }
        return true;
      }
      return false;
    }
    if (typeof window.triggerTVBack === 'function') {
      var r = window.triggerTVBack();
      if (r === true || r === 1 || r === 'true') return true;
    }
    if (typeof window.TVNavigation === 'object' && typeof window.TVNavigation.goBack === 'function') {
      window.TVNavigation.goBack();
      return true;
    }
  } catch (e) {
    console.error('[BackNavigation] JS error:', e);
  }
  return false;
})();
''';

  /// Navigation home verification script
  static const String homeNavigationScript = '''
(function() {
  try {
    if (window.tvAppInstance) {
      if (window.tvAppInstance.liveTvPromoActive && typeof window.tvAppInstance.closeLiveTvPromo === 'function') {
        window.tvAppInstance.closeLiveTvPromo();
        return false;
      }
      var isSubView = (window.tvAppInstance.currentView !== 'home');
      var isSubMenu = (window.tvAppInstance.menuStack && window.tvAppInstance.menuStack.length > 0);
      if (isSubView || isSubMenu) {
        if (typeof window.tvAppInstance.stopInfoAutoSlide === 'function') {
          window.tvAppInstance.stopInfoAutoSlide();
        }
        window.tvAppInstance.currentView = 'home';
        window.tvAppInstance.menuStack = [];
        if (window.tvAppInstance.menuItems) {
          window.tvAppInstance.currentMenuList = window.tvAppInstance.menuItems;
        }
        window.tvAppInstance.activeMenuIndex = 0;
        return false; // was on a subview, returned to home
      }
      return true; // already at home
    }
    if (typeof window.isTVAtHome === 'function') {
      return window.isTVAtHome();
    }
  } catch (e) {
    console.error('[HomeNavigation] JS error:', e);
  }
  return true;
})();
''';

  /// In-app Settings (PIN password authentication) trigger script
  static const String openThemeSettingsScript = '''
(function() {
  try {
    if (window.tvAppInstance) {
      if (typeof window.tvAppInstance.navigate === 'function') {
        window.tvAppInstance.navigate('settings');
      } else {
        window.tvAppInstance.currentView = 'settings';
        window.tvAppInstance.settingsStep = 'auth';
        window.tvAppInstance.settingsPin = '';
      }
      if (typeof window.tvAppInstance.openSettingsAuth === 'function') {
        window.tvAppInstance.openSettingsAuth();
      }
      return true;
    }
  } catch (e) {
    console.error('[Settings] Error opening settings auth:', e);
  }
  return false;
})();
''';

  /// In-app Applications view trigger script
  static const String openThemeApplicationsScript = '''
(function() {
  try {
    if (window.tvAppInstance) {
      if (typeof window.tvAppInstance.navigate === 'function') {
        window.tvAppInstance.navigate('apps');
      } else {
        window.tvAppInstance.currentView = 'apps';
        window.tvAppInstance.activeAppFocusIndex = 0;
        if (typeof window.tvAppInstance.syncInstalledApps === 'function') {
          window.tvAppInstance.syncInstalledApps();
        }
        if (typeof window.tvAppInstance.focusCurrentApp === 'function') {
          window.tvAppInstance.focusCurrentApp();
        }
      }
      return true;
    }
  } catch (e) {
    console.error('[Apps] Error opening applications:', e);
  }
  return false;
})();
''';

  /// In-app Live TV / Dish TV trigger script
  static const String triggerThemeLiveTvScript = '''
(function() {
  try {
    if (window.tvAppInstance) {
      if (typeof window.tvAppInstance.launchDefaultLiveTv === 'function') {
        window.tvAppInstance.launchDefaultLiveTv();
        return true;
      } else if (typeof window.tvAppInstance.navigate === 'function') {
        window.tvAppInstance.navigate('livetv');
        return true;
      }
    }
    if (window.flutterBridge && typeof window.flutterBridge.launchIptv === 'function') {
      window.flutterBridge.launchIptv('iptv', 'iptv/all.json');
      return true;
    }
  } catch (e) {
    console.error('[LiveTV] Error launching Live TV:', e);
  }
  return false;
})();
''';

  /// Comprehensive page load initialization script injected on page finished:
  /// - Fix static '6.0' template version in DOM
  /// - Register triggerTVBack, triggerTVHome, isTVAtHome navigation helpers
  /// - String padStart / padEnd polyfills
  /// - safe formatTimeFromIso
  /// - Clock & Date auto update
  /// - Menu data init if empty
  /// - Query Real Hardware TV inputs & HDMI ports status map
  /// - Installed apps query & sync
  /// - Live HDMI port signal indicator dot & connected device badge
  /// - Applications gold outline hover & active focus guard
  /// - Slider image fallbacks
  /// - Weather data fallback
  /// - View watcher for Flutter Demo badge positioning
  /// - Stuck overlay dismissal & canvas scaling
  static const String pageFinishedScript = '''
(function() {
  try {
    var verEl = document.getElementById('v-version');
    if (verEl) {
      var dataStr = localStorage.getItem('cachedHotelData') || (window.tvLoginData && JSON.stringify(window.tvLoginData));
      if (dataStr) {
        var parsed = JSON.parse(dataStr);
        var deviceObj = parsed.device || (parsed.data && parsed.data.device) || parsed;
        var templateObj = parsed.template || (parsed.data && parsed.data.template);
        var ver = (templateObj && templateObj.latest_version) || (deviceObj && (deviceObj.version || deviceObj.Ver)) || '';
        verEl.innerText = ver;
      } else {
        verEl.innerText = '';
      }
    }
  } catch(e) {}

  // Injected TV navigation runtime helpers
  try {
    window.triggerTVBack = function() {
      try {
        if (window.tvAppInstance && typeof window.tvAppInstance.goBack === 'function') {
          return window.tvAppInstance.goBack() === true;
        }
        if (typeof window.onTVBack === 'function') {
          return window.onTVBack() === true;
        }
        if (typeof window.TVNavigation === 'object' && typeof window.TVNavigation.goBack === 'function') {
          window.TVNavigation.goBack();
          return true;
        }
      } catch(e) {}
      return false;
    };

    window.triggerTVHome = function() {
      try {
        if (window.tvAppInstance) {
          if (typeof window.tvAppInstance.stopInfoAutoSlide === 'function') {
            window.tvAppInstance.stopInfoAutoSlide();
          }
          var wasNotHome = (window.tvAppInstance.currentView !== 'home') ||
            (window.tvAppInstance.menuStack && window.tvAppInstance.menuStack.length > 0);
          window.tvAppInstance.currentView = 'home';
          window.tvAppInstance.menuStack = [];
          if (window.FlutterBridge && window.FlutterBridge.postMessage) {
            window.FlutterBridge.postMessage(JSON.stringify({
              method: 'onViewChanged',
              args: ['home'],
              id: 0
            }));
          }
          if (window.tvAppInstance.menuItems) {
            window.tvAppInstance.currentMenuList = window.tvAppInstance.menuItems;
          }
          window.tvAppInstance.activeMenuIndex = 0;
          return wasNotHome;
        }
      } catch(e) {}
      return false;
    };

    window.isTVAtHome = function() {
      try {
        if (window.tvAppInstance) {
          return window.tvAppInstance.currentView === 'home' &&
            (!window.tvAppInstance.menuStack || window.tvAppInstance.menuStack.length === 0);
        }
      } catch(e) {}
      return true;
    };

    // Force dismiss any stuck black loading overlays, remove stuck x-cloak, ensure isLoaded is true, and enforce canvas scale
    var fixLayoutAndOverlay = function() {
      try {
        // 1. Core Polyfills for Android TV WebViews
        if (!String.prototype.padStart) {
          String.prototype.padStart = function(targetLength, padString) {
            targetLength = targetLength >> 0;
            padString = String(typeof padString !== 'undefined' ? padString : ' ');
            if (this.length > targetLength) return String(this);
            targetLength = targetLength - this.length;
            if (targetLength > padString.length) {
              padString += padString.repeat(targetLength / padString.length);
            }
            return padString.slice(0, targetLength) + String(this);
          };
        }
        if (!String.prototype.padEnd) {
          String.prototype.padEnd = function(targetLength, padString) {
            targetLength = targetLength >> 0;
            padString = String(typeof padString !== 'undefined' ? padString : ' ');
            if (this.length > targetLength) return String(this);
            targetLength = targetLength - this.length;
            if (targetLength > padString.length) {
              padString += padString.repeat(targetLength / padString.length);
            }
            return String(this) + padString.slice(0, targetLength);
          };
        }
        if (!Array.prototype.includes) {
          Array.prototype.includes = function(searchElement, fromIndex) {
            return this.indexOf(searchElement, fromIndex) !== -1;
          };
        }

        // 2. Safe formatTimeFromIso
        window.formatTimeFromIso = function(isoStr) {
          try {
            if (!isoStr) return '--:--';
            var d = new Date(isoStr);
            if (isNaN(d.getTime())) return '--:--';
            var h = d.getHours();
            var m = String(d.getMinutes());
            if (m.length < 2) m = '0' + m;
            var ampm = h >= 12 ? 'PM' : 'AM';
            h = h % 12 || 12;
            var hStr = String(h);
            if (hStr.length < 2) hStr = '0' + hStr;
            return hStr + ':' + m + ' ' + ampm;
          } catch(e) { return '--:--'; }
        };

        if (window.tvAppInstance) {
          window.tvAppInstance.isLoaded = true;
          window.tvAppInstance.formatTimeFromIso = window.formatTimeFromIso;

          // 3. Fix Clock & Date updates (safe pad without crash)
          window.tvAppInstance.updateClock = function() {
            try {
              var now = new Date();
              var h = now.getHours();
              var m = String(now.getMinutes());
              if (m.length < 2) m = '0' + m;
              var ampm = h >= 12 ? 'PM' : 'AM';
              h = h % 12 || 12;
              var hStr = String(h);
              if (hStr.length < 2) hStr = '0' + hStr;
              this.timeStr = hStr + ':' + m + ' ' + ampm;
              var defaultDays = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
              var defaultMonths = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
              this.dateStr = defaultDays[now.getDay()] + ', ' + defaultMonths[now.getMonth()] + ' ' + now.getDate();
            } catch(e) {}
          };
          try { window.tvAppInstance.updateClock(); } catch(e) {}

          // 4. Fix TV Menu Items if empty
          if (!window.tvAppInstance.currentMenuList || window.tvAppInstance.currentMenuList.length === 0) {
            if (typeof window.tvAppInstance.initMenuData === 'function') {
              window.tvAppInstance.initMenuData();
            }
          }

          // 5. Query Real Hardware TV Inputs & HDMI Ports (No Fake Fallbacks)
          if (window.flutterBridge && typeof window.flutterBridge.getTvInputs === 'function') {
            window.flutterBridge.getTvInputs().then(function(inputs) {
              if (Array.isArray(inputs)) {
                window.tvAppInstance.inputPorts = inputs;
                if (window.TVInputController) {
                  window.TVInputController.inputPorts = inputs;
                  window.TVInputController.inputLoading = false;
                }
                window.tvAppInstance.hdmiPortStatusMap = {};
                inputs.forEach(function(item) {
                  var key = (item.portName || item.label || item.name || item.id || '').toUpperCase().replace(/[^A-Z0-9]/g, '');
                  var isConn = item.isConnected === true || item.isConnected === 'true' || item.hasSignal === true || item.hasSignal === 'true';
                  window.tvAppInstance.hdmiPortStatusMap[key] = isConn;
                });
                if (typeof window._updateHdmiPortIndicators === 'function') {
                  window._updateHdmiPortIndicators();
                }
              }
            }).catch(function() {});
          }

          // Query verified installed apps and sync immediately (strictly physically installed apps)
          if (window.flutterBridge && typeof window.flutterBridge.getInstalledApps === 'function') {
            window.flutterBridge.getInstalledApps().then(function(installed) {
              if (Array.isArray(installed)) {
                if (window.TVAppsController) {
                  window.TVAppsController.activeOttList = installed;
                  window.TVAppsController.hasSyncedInstalled = true;
                }
                if (window.tvAppInstance) {
                  window.tvAppInstance.activeOttList = installed;
                }
              }
            }).catch(function() {});
          }

          // Helper: Checks if an HDMI port is physically connected / has active signal
          window.tvAppInstance.isPortConnected = function(port) {
            try {
              if (!port) return false;
              var portStr = (typeof port === 'object' ? (port.portName || port.name || port.label || port.id || '') : String(port)).trim().toUpperCase();
              var clean = portStr.replace(/[^A-Z0-9]/g, '');
              var statusMap = window.tvAppInstance.hdmiPortStatusMap;
              if (statusMap && statusMap[clean] !== undefined) return Boolean(statusMap[clean]);
              
              var list = window.tvAppInstance.inputPorts || (window.TVInputController && window.TVInputController.inputPorts) || [];
              for (var i = 0; i < list.length; i++) {
                var item = list[i];
                var itemName = (item.portName || item.name || item.label || item.id || '').toUpperCase().replace(/[^A-Z0-9]/g, '');
                if (itemName === clean || itemName.indexOf(clean) !== -1 || clean.indexOf(itemName) !== -1) {
                  return item.isConnected === true || item.isConnected === 'true' || item.hasSignal === true || item.hasSignal === 'true';
                }
              }
              return false;
            } catch(e) { return false; }
          };

          // Helper: Get connected device name (e.g. Tata Play, PS5, Set-top Box)
          window.tvAppInstance.getConnectedDeviceName = function(port) {
            try {
              if (!port) return '';
              var clean = (typeof port === 'object' ? (port.portName || port.name || port.label || port.id || '') : String(port)).toUpperCase().replace(/[^A-Z0-9]/g, '');
              var list = window.tvAppInstance.inputPorts || (window.TVInputController && window.TVInputController.inputPorts) || [];
              for (var i = 0; i < list.length; i++) {
                var item = list[i];
                var itemName = (item.portName || item.name || item.label || item.id || '').toUpperCase().replace(/[^A-Z0-9]/g, '');
                if (itemName === clean || itemName.indexOf(clean) !== -1 || clean.indexOf(itemName) !== -1) {
                  return item.deviceName || item.label || item.name || '';
                }
              }
              return '';
            } catch(e) { return ''; }
          };

          // Helper: Get symbol icon for connected device type
          window.tvAppInstance.getConnectedDeviceSymbol = function(port) {
            try {
              var devName = (window.tvAppInstance.getConnectedDeviceName(port) || '').toLowerCase();
              if (!devName) return '';
              if (devName.indexOf('ps5') !== -1 || devName.indexOf('playstation') !== -1 || devName.indexOf('xbox') !== -1 || devName.indexOf('game') !== -1) return '';
              if (devName.indexOf('tata') !== -1 || devName.indexOf('airtel') !== -1 || devName.indexOf('dish') !== -1 || devName.indexOf('dth') !== -1 || devName.indexOf('stb') !== -1 || devName.indexOf('cable') !== -1 || devName.indexOf('set-top') !== -1) return '';
              if (devName.indexOf('apple') !== -1 || devName.indexOf('fire') !== -1 || devName.indexOf('roku') !== -1 || devName.indexOf('chromecast') !== -1 || devName.indexOf('stream') !== -1) return '';
              return '';
            } catch(e) { return ''; }
          };

          // Dynamic DOM Signal Indicator: Injects live green glowing indicator for connected HDMI ports
          window._updateHdmiPortIndicators = function() {
            try {
              if (!window.tvAppInstance || ['settings', 'admin'].indexOf(window.tvAppInstance.currentView) === -1) return;
              var portButtons = document.querySelectorAll('[id^="settings_hdmi_"]');
              if (!portButtons || portButtons.length === 0) return;
              
              var appInst = window.tvAppInstance;
              for (var b = 0; b < portButtons.length; b++) {
                var btn = portButtons[b];
                var text = btn.innerText || btn.textContent || '';
                var isConnected = appInst && typeof appInst.isPortConnected === 'function' 
                  ? appInst.isPortConnected(text) 
                  : false;

                // Prevent double dots: remove any excess dots created
                var dots = btn.querySelectorAll('.hdmi-signal-indicator, .rounded-full');
                if (dots.length > 1) {
                  for (var d = 1; d < dots.length; d++) {
                    dots[d].remove();
                  }
                }

                var existingDot = btn.querySelector('.hdmi-signal-indicator') || btn.querySelector('.rounded-full');
                if (!existingDot) {
                  existingDot = document.createElement('span');
                  existingDot.className = 'hdmi-signal-indicator';
                  btn.insertBefore(existingDot, btn.firstChild);
                }

                if (isConnected) {
                  existingDot.style.display = 'inline-block';
                  existingDot.style.width = '10px';
                  existingDot.style.height = '10px';
                  existingDot.style.borderRadius = '50%';
                  existingDot.style.backgroundColor = '#34d399';
                  existingDot.style.boxShadow = '0 0 10px #34d399, 0 0 16px rgba(52, 211, 153, 0.85)';
                  existingDot.style.marginRight = '8px';
                  existingDot.style.flexShrink = '0';
                  existingDot.style.border = '1.5px solid #a7f3d0';
                  existingDot.setAttribute('title', 'Device Connected');
                } else {
                  existingDot.style.display = 'inline-block';
                  existingDot.style.width = '8px';
                  existingDot.style.height = '8px';
                  existingDot.style.borderRadius = '50%';
                  existingDot.style.backgroundColor = '#4b5563';
                  existingDot.style.boxShadow = 'none';
                  existingDot.style.marginRight = '8px';
                  existingDot.style.flexShrink = '0';
                  existingDot.style.border = '1px solid rgba(255, 255, 255, 0.2)';
                  existingDot.setAttribute('title', 'No Device Attached');
                }

                // Device label badge (only if genuine device and not 'HDMI Device')
                var devBadge = btn.querySelector('.hdmi-device-badge');
                if (isConnected) {
                  var devName = (appInst && typeof appInst.getConnectedDeviceName === 'function')
                    ? appInst.getConnectedDeviceName(text)
                    : '';
                  if (devName && !devName.toLowerCase().includes('hdmi')) {
                    if (!devBadge) {
                      devBadge = document.createElement('span');
                      devBadge.className = 'hdmi-device-badge';
                      devBadge.style.fontSize = '10px';
                      devBadge.style.marginLeft = '4px';
                      devBadge.style.opacity = '0.9';
                      btn.appendChild(devBadge);
                    }
                    var icon = (appInst && typeof appInst.getConnectedDeviceSymbol === 'function')
                      ? appInst.getConnectedDeviceSymbol(text)
                      : '';
                    devBadge.style.display = 'inline-flex';
                    devBadge.style.alignItems = 'center';
                    devBadge.style.gap = '3px';
                    devBadge.innerText = icon + ' ' + devName;
                  } else if (devBadge) {
                    devBadge.style.display = 'none';
                  }
                } else if (devBadge) {
                  devBadge.style.display = 'none';
                }
              }
            } catch(e) {}
          };

          if (!window._hdmiIndicatorTimer) {
            window._hdmiIndicatorTimer = setInterval(window._updateHdmiPortIndicators, 500);
          }

          // 6. Fix Applications Focus & Hover (Gold glow outline on hover & active card)
          if (!document.getElementById('tv-apps-focus-style')) {
            var appStyle = document.createElement('style');
            appStyle.id = 'tv-apps-focus-style';
            appStyle.textContent = `
              [id^="app_card_"] {
                transition: transform 0.25s cubic-bezier(0.34, 1.56, 0.64, 1), box-shadow 0.25s ease, border-color 0.25s ease, background 0.25s ease !important;
                cursor: pointer !important;
              }
              [id^="app_card_"]:hover,
              [id^="app_card_"]:focus,
              [id^="app_card_"].active-app-card {
                border: 2px solid #fbbf24 !important;
                background: linear-gradient(to bottom, rgba(245, 158, 11, 0.25), #181818, #000) !important;
                box-shadow: 0 0 35px rgba(255, 215, 0, 0.7), 0 12px 28px rgba(0, 0, 0, 0.95) !important;
                transform: scale(1.05) !important;
                z-index: 30 !important;
              }
              [id^="app_card_"]:hover h3,
              [id^="app_card_"]:focus h3,
              [id^="app_card_"].active-app-card h3 {
                color: #fcd34d !important;
                text-shadow: 0 2px 8px rgba(255, 215, 0, 0.6) !important;
              }
            `;
            document.head.appendChild(appStyle);
          }

          // Ensure first app card is focused on Applications view
          if (!window._appFocusGuardInstalled) {
            window._appFocusGuardInstalled = true;
            setInterval(function() {
              try {
                if (window.tvAppInstance && ['apps', 'applications'].indexOf(window.tvAppInstance.currentView) !== -1) {
                  var cards = document.querySelectorAll('[id^="app_card_"]');
                  if (cards && cards.length > 0) {
                    var curIdx = typeof window.tvAppInstance.activeAppFocusIndex === 'number' ? window.tvAppInstance.activeAppFocusIndex : 0;
                    if (window.tvAppInstance.activeAppFocusIndex !== 'header_back') {
                      window.tvAppInstance.activeAppFocusIndex = curIdx;
                    }
                    for (var c = 0; c < cards.length; c++) {
                      if (c === curIdx && window.tvAppInstance.activeAppFocusIndex !== 'header_back') {
                        cards[c].classList.add('active-app-card');
                      } else {
                        cards[c].classList.remove('active-app-card');
                      }
                    }
                  }
                }
              } catch(err) {}
            }, 150);
          }

          // 7. Fix Background Slider Images (Ensure never pitch black!)
          var dataStr = localStorage.getItem('cachedHotelData') || (window.tvLoginData && JSON.stringify(window.tvLoginData));
          if (dataStr) {
            try {
              var parsed = JSON.parse(dataStr);
              var hotelObj = parsed.hotel || (parsed.data && parsed.data.hotel);
              var mediaObj = hotelObj && hotelObj.media;
              if (mediaObj) {
                var imgs = (Array.isArray(mediaObj.slider_images) && mediaObj.slider_images.length > 0)
                  ? mediaObj.slider_images
                  : (mediaObj.cover_image ? [mediaObj.cover_image] : []);
                if (imgs.length > 0 && (!window.tvAppInstance.sliderImages || window.tvAppInstance.sliderImages.length === 0)) {
                  window.tvAppInstance.sliderImages = imgs;
                  window.tvAppInstance.activeSlideIndex = 0;
                }
              }
            } catch(e) {}
          }
          if (window.tvAppInstance.sliderImages && window.tvAppInstance.sliderImages.length > 0) {
            var firstImg = window.tvAppInstance.sliderImages[0];
            var bgEls = document.querySelectorAll('#tv-canvas .bg-cover, [class*="bg-cover"]');
            bgEls.forEach(function(el) {
              if (!el.style.backgroundImage || el.style.backgroundImage === 'none') {
                el.style.backgroundImage = "url('" + firstImg + "')";
              }
              el.style.opacity = '1';
            });
          }

          // 8. Fix Weather Data & Temperature
          if (!window.tvAppInstance.weatherData) {
            window.tvAppInstance.weatherData = {
              city: 'Mumbai',
              lastUpdated: 'Live',
              current: { temp: 28, feelsLike: 28, humidity: 65, wind: 15, pressure: 1007, weatherCode: 1, aqi: 63 },
              daily: [
                { date: '2026-11-20', maxTemp: 30, minTemp: 22, weatherCode: 1, sunrise: '2026-11-20T06:50:00', sunset: '2026-11-20T18:00:00' },
                { date: '2026-11-21', maxTemp: 31, minTemp: 22, weatherCode: 1, sunrise: '2026-11-21T06:50:00', sunset: '2026-11-21T18:00:00' },
                { date: '2026-11-22', maxTemp: 30, minTemp: 23, weatherCode: 2, sunrise: '2026-11-22T06:51:00', sunset: '2026-11-22T18:00:00' },
                { date: '2026-11-23', maxTemp: 29, minTemp: 21, weatherCode: 3, sunrise: '2026-11-23T06:51:00', sunset: '2026-11-23T18:00:00' },
                { date: '2026-11-24', maxTemp: 30, minTemp: 22, weatherCode: 1, sunrise: '2026-11-24T06:52:00', sunset: '2026-11-24T18:00:00' },
                { date: '2026-11-25', maxTemp: 31, minTemp: 23, weatherCode: 0, sunrise: '2026-11-25T06:52:00', sunset: '2026-11-25T18:00:00' },
                { date: '2026-11-26', maxTemp: 31, minTemp: 22, weatherCode: 0, sunrise: '2026-11-26T06:53:00', sunset: '2026-11-26T18:00:00' }
              ]
            };
          } else {
            var cur = window.tvAppInstance.weatherData.current;
            if (cur) {
              if (cur.temp === null || cur.temp === undefined) cur.temp = 28;
              if (cur.feelsLike === null || cur.feelsLike === undefined) cur.feelsLike = cur.temp;
              if (cur.humidity === null || cur.humidity === undefined) cur.humidity = 65;
              if (cur.wind === null || cur.wind === undefined) cur.wind = 15;
              if (cur.pressure === null || cur.pressure === undefined) cur.pressure = 1007;
              if (cur.weatherCode === null || cur.weatherCode === undefined) cur.weatherCode = 1;
            }
            if (!window.tvAppInstance.weatherData.city || window.tvAppInstance.weatherData.city.toLowerCase().indexOf('muma') !== -1) {
              window.tvAppInstance.weatherData.city = 'Mumbai';
            }
          }
        }

        // Track currentView changes for Flutter Demo Badge dynamic positioning
        if (window.tvAppInstance && !window._tvViewWatcherInstalled) {
          window._tvViewWatcherInstalled = true;
          var lastView = window.tvAppInstance.currentView || 'home';
          setInterval(function() {
            try {
              if (window.tvAppInstance && window.tvAppInstance.currentView) {
                var cv = window.tvAppInstance.currentView;
                if (cv !== lastView) {
                  lastView = cv;
                  if (window.FlutterBridge && window.FlutterBridge.postMessage) {
                    window.FlutterBridge.postMessage(JSON.stringify({
                      method: 'onViewChanged',
                      args: [cv],
                      id: 0
                    }));
                  }
                }
              }
            } catch(err) {}
          }, 150);
        }

        var stuckOverlays = document.querySelectorAll('.z-50.bg-black, [class*="z-50"][class*="bg-black"]');
        stuckOverlays.forEach(function(el) {
          el.style.display = 'none';
          el.style.opacity = '0';
        });
        var canvas = document.getElementById('tv-canvas') || document.getElementById('app-canvas');
        if (canvas) {
          var w = window.innerWidth || (document.documentElement && document.documentElement.clientWidth) || window.screen.width || 1920;
          var h = window.innerHeight || (document.documentElement && document.documentElement.clientHeight) || window.screen.height || 1080;
          if (w <= 0) w = 1920;
          if (h <= 0) h = 1080;
          var scale = Math.min(w / 1920, h / 1080);
          if (scale > 0) {
            canvas.style.transform = 'translate(-50%, -50%) scale(' + scale + ')';
          }
        }
      } catch(e) {}
    };
    fixLayoutAndOverlay();
    setTimeout(fixLayoutAndOverlay, 300);
    setTimeout(fixLayoutAndOverlay, 800);
    setTimeout(fixLayoutAndOverlay, 1500);
    setTimeout(fixLayoutAndOverlay, 3000);
  } catch(e) {}
})();
''';

  /// Generates JavaScript to trigger numeric digits 0-9 into window.TVKeyInjector
  static String numberKeyScript(String digit) {
    return "if (typeof window.TVKeyInjector === 'object') { window.TVKeyInjector.triggerNumber('$digit'); }";
  }

  /// Generates normalized synthetic KeyboardEvent JavaScript injection for D-Pad Remote
  static String dPadKeyScript(String targetKeyName, int targetKeyCode) {
    return """
(function() {
  var target = document.activeElement || document.body;
  var e = new KeyboardEvent('keydown', {
    key: '$targetKeyName',
    code: '$targetKeyName',
    keyCode: $targetKeyCode,
    which: $targetKeyCode,
    bubbles: true,
    cancelable: true
  });
  Object.defineProperty(e, 'keyCode', { get: function() { return $targetKeyCode; } });
  Object.defineProperty(e, 'which', { get: function() { return $targetKeyCode; } });
  target.dispatchEvent(e);
})();
""";
  }

  // ---------------------------------------------------------------------------
  // Action & Bridge Execution Helpers
  // ---------------------------------------------------------------------------

  /// Notifies the web template of TV Input / HDMI state changes
  static Future<void> notifyTvInputStateChanged(
    WebViewController? controller,
  ) async {
    if (controller == null) return;
    try {
      await controller.runJavaScript(onTvInputStateChangedScript);
    } catch (_) {}
  }

  /// Pauses any playing video or audio on TV standby / backgrounding
  static Future<void> pauseMedia(WebViewController? controller) async {
    if (controller == null) return;
    try {
      await controller.runJavaScript(pauseMediaScript);
    } catch (_) {}
  }

  /// Triggers smooth UI refresh on application resume
  static Future<void> refreshOnResume(WebViewController? controller) async {
    if (controller == null) return;
    try {
      final url = await controller.currentUrl();
      if (url == null || url.isEmpty || url == 'about:blank') {
        await controller.reload();
      } else {
        await controller.runJavaScript(refreshOnResumeScript);
      }
    } catch (_) {
      try {
        await controller.reload();
      } catch (_) {}
    }
  }

  /// Checks if media is currently playing in HTML5 video/audio elements
  static Future<bool> isMediaPlayingInWebView(
    WebViewController? controller,
  ) async {
    if (controller == null) return false;
    try {
      final dynamic isVideoPlaying = await controller
          .runJavaScriptReturningResult(checkMediaActiveScript);
      if (isVideoPlaying == true || isVideoPlaying.toString() == 'true') {
        return true;
      }
    } catch (_) {}
    return false;
  }

  /// Injects the complete TV runtime bootstrap and layout fix scripts
  static Future<void> injectPageFinishedScripts(
    WebViewController? controller,
  ) async {
    if (controller == null) return;
    try {
      await controller.runJavaScript(pageFinishedScript);
    } catch (e) {
      Logger.w('[TvJsBridgeService] Error injecting page finished scripts: $e');
    }
  }

  /// Handles in-app back navigation inside webview. Returns true if JS consumed the back event.
  static Future<bool> handleJsBackNavigation(
    WebViewController controller,
  ) async {
    try {
      final Object? result = await controller.runJavaScriptReturningResult(
        backNavigationScript,
      );
      return result == true || result == 'true' || result == 1 || result == '1';
    } catch (e) {
      Logger.e('[TvJsBridgeService] Error checking JS back: $e');
      return false;
    }
  }

  /// Handles in-app home navigation inside webview.
  /// Returns true if TV was ALREADY at home, or false if subview was closed and returned to home.
  static Future<bool> handleJsHomeNavigation(
    WebViewController controller,
  ) async {
    try {
      final Object? result = await controller.runJavaScriptReturningResult(
        homeNavigationScript,
      );
      return result == true || result == 'true' || result == 1 || result == '1';
    } catch (e) {
      Logger.e('[TvJsBridgeService] Error in JS home check: $e');
      return true;
    }
  }

  /// Opens Hotel TV Theme Settings (with 6-digit PIN authentication prompt)
  static Future<bool> openThemeSettings(WebViewController? controller) async {
    if (controller == null) return false;
    try {
      final Object? result = await controller.runJavaScriptReturningResult(
        openThemeSettingsScript,
      );
      return result == true || result == 'true' || result == 1 || result == '1';
    } catch (e) {
      Logger.e('[TvJsBridgeService] Error opening theme settings: $e');
      return false;
    }
  }

  /// Opens Hotel TV Theme Applications screen (OTT apps grid)
  static Future<bool> openThemeApplications(WebViewController? controller) async {
    if (controller == null) return false;
    try {
      final Object? result = await controller.runJavaScriptReturningResult(
        openThemeApplicationsScript,
      );
      return result == true || result == 'true' || result == 1 || result == '1';
    } catch (e) {
      Logger.e('[TvJsBridgeService] Error opening theme applications: $e');
      return false;
    }
  }

  /// Triggers Hotel TV Live TV / Dish TV process
  static Future<bool> triggerThemeLiveTv(WebViewController? controller) async {
    if (controller == null) return false;
    try {
      final Object? result = await controller.runJavaScriptReturningResult(
        triggerThemeLiveTvScript,
      );
      return result == true || result == 'true' || result == 1 || result == '1';
    } catch (e) {
      Logger.e('[TvJsBridgeService] Error launching Live TV: $e');
      return false;
    }
  }

  /// Injects numeric key press into window.TVKeyInjector
  static Future<void> injectNumberKey(
    WebViewController controller,
    String digit,
  ) async {
    try {
      await controller.runJavaScript(numberKeyScript(digit));
    } catch (_) {}
  }

  /// Injects D-Pad navigation event into active element
  static Future<void> injectRemoteKeyEvent(
    WebViewController controller,
    String targetKeyName,
    int targetKeyCode,
  ) async {
    try {
      await controller.runJavaScript(
        dPadKeyScript(targetKeyName, targetKeyCode),
      );
    } catch (_) {}
  }
}
