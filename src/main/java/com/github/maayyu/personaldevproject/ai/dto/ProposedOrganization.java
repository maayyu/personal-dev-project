package com.github.maayyu.personaldevproject.ai.dto;

import java.util.List;

/**
 * どのような整理構造を提案するか
 * ProposedOrganization
 * 
 * @param nodeKey
 * @param organizationId
 * @param name
 * @param children
 */
public record ProposedOrganization(String nodeKey, Long organizationId, String name,
        List<ProposedOrganization> children) {

}
