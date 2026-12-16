package com.aria.companion.protocol;

import java.util.List;
import java.util.Optional;

/**
 * Pure-Java contract exposed by Team B for Team F to obtain sanitized, privacy-safe external
 * documentation lookup descriptors for unfamiliar objects or mods.
 */
public interface ExternalKnowledgeLookupPort {
    Optional<ExternalKnowledgeLookupDescriptor> buildDescriptorForObject(PerceivedObjectSnapshot perceivedObject);

    Optional<ExternalKnowledgeLookupDescriptor> buildDescriptorForMod(InstalledModMetadata mod);

    List<ExternalKnowledgeLookupDescriptor> buildLookupDescriptorsForBundle(
            List<PerceivedObjectSnapshot> perceivedObjects, String lookupHint, int maxDescriptors);
}
