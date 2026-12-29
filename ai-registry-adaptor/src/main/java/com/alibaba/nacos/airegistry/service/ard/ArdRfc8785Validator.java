/*
 * Copyright 1999-2026 Alibaba Group Holding Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.nacos.airegistry.service.ard;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;

/** Check the I-JSON constraints before publishing a discovery document, without reordering its bytes. */
final class ArdRfc8785Validator {
    
    private static final ObjectMapper JSON = new ObjectMapper()
        .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    
    private ArdRfc8785Validator() {
    }
    
    static void validate(Object document) {
        check(JSON.valueToTree(document));
    }
    
    static void validateJson(String json) {
        try {
            check(JSON.readTree(json));
        } catch (IOException e) {
            throw new IllegalStateException("Invalid ARD discovery document", e);
        }
    }
    
    private static void check(JsonNode node) {
        if (node.isTextual()) {
            checkString(node.textValue());
        } else if (node.isNumber() && !Double.isFinite(node.doubleValue())) {
            throw new IllegalStateException("Non-finite discovery number");
        } else if (node.isContainerNode()) {
            node.fieldNames().forEachRemaining(ArdRfc8785Validator::checkString);
            node.forEach(ArdRfc8785Validator::check);
        }
    }
    
    private static void checkString(String value) {
        if (value.codePoints().anyMatch(c -> c >= 0xd800 && c <= 0xdfff)) {
            throw new IllegalStateException("Invalid Unicode in ARD discovery document");
        }
    }
}
