import 'package:flutter/material.dart';

/// TV Exit Demo Confirmation Dialog styled for 10-foot TV UI with high contrast D-Pad focus
class TvExitDemoDialog extends StatelessWidget {
  final Future<void> Function() onConfirm;

  const TvExitDemoDialog({Key? key, required this.onConfirm}) : super(key: key);

  /// Helper to display the dialog with barrier dismissal
  static Future<void> show(
    BuildContext context, {
    required Future<void> Function() onConfirm,
  }) {
    return showDialog(
      context: context,
      barrierDismissible: true,
      builder: (ctx) => TvExitDemoDialog(onConfirm: onConfirm),
    );
  }

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      backgroundColor: const Color(0xFF1B0F2A),
      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
      title: const Row(
        children: [
          Icon(Icons.tv, color: Colors.amber, size: 24),
          SizedBox(width: 8),
          Text(
            'Exit Demo Mode?',
            style: TextStyle(color: Colors.white, fontWeight: FontWeight.bold),
          ),
        ],
      ),
      content: const Text(
        'Are you sure you want to exit Demo Mode?',
        style: TextStyle(color: Colors.white70),
      ),
      actions: [
        TextButton(
          autofocus: true,
          style: ButtonStyle(
            foregroundColor: WidgetStateProperty.resolveWith((states) {
              if (states.contains(WidgetState.focused))
                return Colors.amberAccent;
              return Colors.white70;
            }),
            backgroundColor: WidgetStateProperty.resolveWith((states) {
              if (states.contains(WidgetState.focused)) return Colors.white12;
              return Colors.transparent;
            }),
            side: WidgetStateProperty.resolveWith((states) {
              if (states.contains(WidgetState.focused)) {
                return const BorderSide(color: Colors.amberAccent, width: 2);
              }
              return const BorderSide(color: Colors.white24, width: 1);
            }),
            padding: WidgetStateProperty.all(
              const EdgeInsets.symmetric(horizontal: 22, vertical: 12),
            ),
            shape: WidgetStateProperty.all(
              RoundedRectangleBorder(borderRadius: BorderRadius.circular(8)),
            ),
          ),
          onPressed: () => Navigator.of(context).pop(),
          child: const Text(
            'No',
            style: TextStyle(fontSize: 16, fontWeight: FontWeight.bold),
          ),
        ),
        ElevatedButton(
          style: ButtonStyle(
            backgroundColor: WidgetStateProperty.resolveWith((states) {
              if (states.contains(WidgetState.focused))
                return Colors.amber.shade600;
              return Colors.amber.shade800;
            }),
            foregroundColor: WidgetStateProperty.all(Colors.black),
            side: WidgetStateProperty.resolveWith((states) {
              if (states.contains(WidgetState.focused)) {
                return const BorderSide(color: Colors.white, width: 2);
              }
              return BorderSide.none;
            }),
            elevation: WidgetStateProperty.resolveWith((states) {
              if (states.contains(WidgetState.focused)) return 8;
              return 2;
            }),
            padding: WidgetStateProperty.all(
              const EdgeInsets.symmetric(horizontal: 24, vertical: 12),
            ),
            shape: WidgetStateProperty.all(
              RoundedRectangleBorder(borderRadius: BorderRadius.circular(8)),
            ),
          ),
          onPressed: () async {
            Navigator.of(context).pop();
            await onConfirm();
          },
          child: const Text(
            'Yes',
            style: TextStyle(fontSize: 16, fontWeight: FontWeight.bold),
          ),
        ),
      ],
    );
  }
}
