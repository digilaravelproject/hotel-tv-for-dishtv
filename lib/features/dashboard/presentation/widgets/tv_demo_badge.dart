import 'package:flutter/material.dart';

/// Floating badge displaying Demo Mode status and remaining trial days
class TvDemoBadge extends StatelessWidget {
  final bool isVisible;
  final int demoDaysLeft;

  const TvDemoBadge({
    Key? key,
    this.isVisible = true,
    required this.demoDaysLeft,
  }) : super(key: key);

  @override
  Widget build(BuildContext context) {
    return AnimatedOpacity(
      opacity: isVisible ? 1.0 : 0.0,
      duration: const Duration(milliseconds: 300),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 4),
        decoration: BoxDecoration(
          color: Colors.black.withValues(alpha: 0.85),
          borderRadius: BorderRadius.circular(16),
          border: Border.all(color: Colors.amber.shade500, width: 1.0),
          boxShadow: [
            BoxShadow(
              color: Colors.black.withValues(alpha: 0.4),
              blurRadius: 8,
              offset: const Offset(0, 2),
            ),
          ],
        ),
        child: Row(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(Icons.bolt_rounded, color: Colors.amber.shade400, size: 14),
            const SizedBox(width: 5),
            Text(
              demoDaysLeft > 0
                  ? 'Demo Mode • $demoDaysLeft days left'
                  : 'Demo Mode',
              style: const TextStyle(
                color: Colors.white,
                fontSize: 11,
                fontWeight: FontWeight.w600,
                letterSpacing: 0.2,
              ),
            ),
          ],
        ),
      ),
    );
  }
}
