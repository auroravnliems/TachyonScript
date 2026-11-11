package dev.tachyonscript.security;

import java.util.List;
import java.util.Set;

/**
 * Turns findings into a decision. Compiler findings warn from MEDIUM up; LOW and INFO are
 * advisory notes kept in the audit only. Only CRITICAL compiler-backed evidence blocks a
 * revision; an AI finding blocks only when it confirms such evidence on an exact node.
 */
public final class SecurityPolicyEngine {
    /** Rule IDs the compiler-backed analyzer reports; {@code security.ignored-rules} accepts these and categories. */
    public static final Set<String> STATIC_RULES = Set.of("TASK_QUOTA", "TASK_INTERVAL", "LOOP_NO_EXIT", "SECRET_LITERAL",
            "SECRET_GLOBAL", "RECURSIVE_FLOW", "COMMAND_TAINT", "DANGEROUS_COMMAND", "DYNAMIC_COMMAND", "PRIVILEGED_OPERATION",
            "SERVER_CONTROL", "NETWORK_PRIVATE_TARGET", "NETWORK_DYNAMIC_TARGET", "NETWORK_SECRET", "FILES_ESCAPE",
            "FILES_DYNAMIC_PATH", "SQL_TAINT", "SQL_DYNAMIC", "SCHEDULING_IN_LOOP", "SCHEDULING_FROM_TASK",
            "RECONSTRUCTED_COMMAND", "UNCLASSIFIED_IO", "QWEN_SEMANTIC", "QWEN_UNGROUNDED", "ANALYSIS_INCOMPLETE");

    private SecurityPolicyEngine() { }

    public static SecurityDecision decide(List<SecurityFinding> findings, SecurityOptions options) {
        boolean warn = false;
        for (SecurityFinding finding : findings) {
            if (ignored(finding, options)) continue;
            if (finding.origin() != SecurityFinding.Origin.AI && finding.severity() == SecuritySeverity.CRITICAL
                    && finding.concreteEvidence()) return SecurityDecision.QUARANTINE;
            if (finding.origin() == SecurityFinding.Origin.AI && finding.severity() == SecuritySeverity.CRITICAL
                    && finding.confidence() >= options.ai().disableConfidence() && finding.location().known()
                    && finding.concreteEvidence() && !finding.nodeId().isBlank() && !finding.evidence().isBlank())
                return SecurityDecision.QUARANTINE;
            boolean serious = finding.severity().compareTo(SecuritySeverity.MEDIUM) >= 0;
            warn |= serious && (finding.origin() != SecurityFinding.Origin.AI || finding.confidence() >= options.ai().warnConfidence());
        }
        return warn ? SecurityDecision.WARN : SecurityDecision.ALLOW;
    }

    /** An administrator listed this finding's rule or category in {@code security.ignored-rules}. */
    public static boolean ignored(SecurityFinding finding, SecurityOptions options) {
        return !options.ignoredRules().isEmpty() && (options.ignoredRules().contains(finding.ruleId())
                || options.ignoredRules().contains(finding.category().name()));
    }
}
