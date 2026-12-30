/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright virtualcitysystems GmbH <https://vc.systems>
 */

package org.citydb.io.citygml.reader.preprocess;

import org.citydb.io.citygml.reader.util.FeatureHelper;
import org.citygml4j.core.model.cityobjectgroup.CityObjectGroup;
import org.citygml4j.core.model.cityobjectgroup.RoleProperty;
import org.citygml4j.core.model.core.AbstractCityObjectReference;
import org.citygml4j.core.model.core.AbstractFeature;
import org.citygml4j.core.visitor.ObjectWalker;

import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

public class CityObjectGroupRemover {
    private final ConcurrentLinkedQueue<CityObjectGroup> groups;
    private final Set<String> removedIds = ConcurrentHashMap.newKeySet();
    private final MemberProcessor memberProcessor = new MemberProcessor();

    CityObjectGroupRemover(ConcurrentLinkedQueue<CityObjectGroup> groups) {
        this.groups = groups;
    }

    Collection<CityObjectGroup> getCityObjectGroups() {
        return groups;
    }

    boolean hasCityObjectGroups() {
        return !groups.isEmpty();
    }

    public void removeMembers(AbstractFeature feature) {
        feature.accept(memberProcessor);
    }

    public void postprocess() {
        do {
            if (!removedIds.isEmpty()) {
                groups.forEach(this::removeReferences);
                removedIds.clear();
            }

            // removing an empty group can leave its parent group empty
            groups.removeIf(this::removeIfEmpty);
        } while (!removedIds.isEmpty());
    }

    void clear() {
        removedIds.clear();
    }

    private void removeReferences(CityObjectGroup group) {
        if (isRemoved(group.getGroupParent())) {
            group.setGroupParent(null);
        }

        if (group.isSetGroupMembers()) {
            group.getGroupMembers().removeIf(this::isRemoved);
        }
    }

    private boolean removeIfEmpty(CityObjectGroup group) {
        if (group.isSetGroupMembers()) {
            return false;
        }

        if (group.getId() != null) {
            removedIds.add(group.getId());
        }

        return true;
    }

    private boolean isRemoved(RoleProperty property) {
        return property.getObject() != null
                && isRemoved(property.getObject().getGroupMember());
    }

    private boolean isRemoved(AbstractCityObjectReference reference) {
        return reference != null
                && reference.getHref() != null
                && removedIds.contains(FeatureHelper.getIdFromReference(reference.getHref()));
    }

    private class MemberProcessor extends ObjectWalker {
        @Override
        public void visit(AbstractFeature feature) {
            if (feature.getId() != null) {
                removedIds.add(feature.getId());
            }
        }
    }
}
