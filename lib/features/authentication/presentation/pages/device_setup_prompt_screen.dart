import 'package:flutter/material.dart';
import '../../../../core/widget/tv_focusable.dart';
import '../../../../core/widget/tv_network_status_header.dart';
import '../../../../core/utils/ui_spacer.dart';

class DeviceSetupPromptScreen extends StatefulWidget {
  final VoidCallback onOpenSettings;

  const DeviceSetupPromptScreen({
    Key? key,
    required this.onOpenSettings,
  }) : super(key: key);

  @override
  State<DeviceSetupPromptScreen> createState() => _DeviceSetupPromptScreenState();
}

class _DeviceSetupPromptScreenState extends State<DeviceSetupPromptScreen> {
  final FocusNode _openSettingsFocus = FocusNode();

  @override
  void dispose() {
    _openSettingsFocus.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      backgroundColor: const Color(0xFF0F081D),
      body: Stack(
        children: [
          // Ambient background glow
          Positioned(
            top: -100,
            right: -100,
            child: Container(
              width: 400,
              height: 400,
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                color: const Color(0xFF7C3AED).withOpacity(0.15),
              ),
            ),
          ),
          Positioned(
            bottom: -120,
            left: -100,
            child: Container(
              width: 450,
              height: 450,
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                color: const Color(0xFFF59E0B).withOpacity(0.08),
              ),
            ),
          ),

          // Top Header
          const Positioned(
            top: 24,
            right: 36,
            child: TvNetworkStatusHeader(showSettings: false),
          ),

          // Main Center Card
          Center(
            child: SingleChildScrollView(
              child: Container(
                width: 580,
                padding: const EdgeInsets.symmetric(horizontal: 36, vertical: 30),
                decoration: BoxDecoration(
                  color: const Color(0xFF1B112E).withOpacity(0.92),
                  borderRadius: BorderRadius.circular(24),
                  border: Border.all(
                    color: Colors.white.withOpacity(0.14),
                    width: 1.2,
                  ),
                  boxShadow: [
                    BoxShadow(
                      color: Colors.black.withOpacity(0.65),
                      blurRadius: 36,
                      spreadRadius: 4,
                    ),
                  ],
                ),
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    // Badge Icon
                    Container(
                      width: 60,
                      height: 60,
                      decoration: BoxDecoration(
                        color: const Color(0xFFF59E0B).withOpacity(0.18),
                        shape: BoxShape.circle,
                        border: Border.all(
                          color: const Color(0xFFF59E0B).withOpacity(0.4),
                          width: 1.4,
                        ),
                      ),
                      child: const Center(
                        child: Icon(
                          Icons.tune_rounded,
                          color: Color(0xFFFBBF24),
                          size: 30,
                        ),
                      ),
                    ),
                    UiSpacer.vSpace(18),

                    // Title
                    const Text(
                      'Device Setup & Optimization',
                      textAlign: TextAlign.center,
                      style: TextStyle(
                        color: Colors.white,
                        fontSize: 22,
                        fontWeight: FontWeight.bold,
                        letterSpacing: 0.3,
                      ),
                    ),
                    UiSpacer.vSpace(8),

                    // Description
                    Text(
                      'Complete this quick 1-step setup to enable automated remote controls and TV features for your hotel room.',
                      textAlign: TextAlign.center,
                      style: TextStyle(
                        color: Colors.white.withOpacity(0.7),
                        fontSize: 13.5,
                        height: 1.4,
                      ),
                    ),
                    UiSpacer.vSpace(22),

                    // Instruction Step Card
                    Container(
                      width: double.infinity,
                      padding: const EdgeInsets.all(16),
                      decoration: BoxDecoration(
                        color: Colors.white.withOpacity(0.05),
                        borderRadius: BorderRadius.circular(16),
                        border: Border.all(
                          color: Colors.white.withOpacity(0.10),
                        ),
                      ),
                      child: Row(
                        children: [
                          Container(
                            padding: const EdgeInsets.all(10),
                            decoration: BoxDecoration(
                              color: const Color(0xFF38BDF8).withOpacity(0.18),
                              borderRadius: BorderRadius.circular(12),
                            ),
                            child: const Icon(
                              Icons.toggle_on_rounded,
                              color: Color(0xFF38BDF8),
                              size: 26,
                            ),
                          ),
                          const SizedBox(width: 14),
                          Expanded(
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                const Text(
                                  'Enable "USB Debugging"',
                                  style: TextStyle(
                                    color: Colors.white,
                                    fontSize: 15,
                                    fontWeight: FontWeight.bold,
                                  ),
                                ),
                                const SizedBox(height: 3),
                                Text(
                                  'Click the button below to open system settings, scroll to "USB Debugging", and toggle it ON.',
                                  style: TextStyle(
                                    color: Colors.white.withOpacity(0.65),
                                    fontSize: 12,
                                    height: 1.35,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ],
                      ),
                    ),
                    UiSpacer.vSpace(24),

                    // Action Button (Single Primary Button)
                    SizedBox(
                      width: double.infinity,
                      child: TvFocusable(
                        focusNode: _openSettingsFocus,
                        autofocus: true,
                        scaleFactor: 1.03,
                        onTap: widget.onOpenSettings,
                        child: Container(
                          height: 50,
                          alignment: Alignment.center,
                          decoration: BoxDecoration(
                            gradient: const LinearGradient(
                              colors: [Color(0xFFF59E0B), Color(0xFFD97706)],
                            ),
                            borderRadius: BorderRadius.circular(14),
                            boxShadow: [
                              BoxShadow(
                                color: const Color(0xFFF59E0B).withOpacity(0.35),
                                blurRadius: 16,
                                spreadRadius: 1,
                              ),
                            ],
                          ),
                          child: const Row(
                            mainAxisAlignment: MainAxisAlignment.center,
                            children: [
                              Icon(Icons.settings_suggest_rounded, color: Colors.black, size: 22),
                              SizedBox(width: 10),
                              Text(
                                'Open System Settings',
                                style: TextStyle(
                                  color: Colors.black,
                                  fontSize: 15.5,
                                  fontWeight: FontWeight.bold,
                                ),
                              ),
                            ],
                          ),
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
