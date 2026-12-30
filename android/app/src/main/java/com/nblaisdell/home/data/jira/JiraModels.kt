package com.nblaisdell.home.data.jira

/** Which of Jira's three groups a status belongs to. DONE means the issue is closed. */
enum class JiraStatusCategory { TODO, IN_PROGRESS, DONE }

/** What a [com.nblaisdell.home.data.local.JiraChoiceEntity] chooses. */
enum class JiraChoiceKind { PROJECT, EPIC }

/** Why the server's last refresh from Jira failed. */
enum class JiraProblem {
    /** The token is wrong, expired or lacks access. */
    AUTH,
    UNREACHABLE,
    RATE_LIMITED,
    UNEXPECTED,
}
