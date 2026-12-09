package com.github.maayyu.personaldevproject.ai.dto;

import java.util.List;

/**
 * AIによる未確定の再整理提案全体を保持するDTO。
 *
 * @param organizations 提案された整理先の階層構造
 * @param assignments   対象メモの所属先
 */
public record ProposedResult(List<ProposedOrganization> organizations, List<ProposedMemoAssignment> assignments) {
}
