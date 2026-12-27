package willow.train.hexie.traincontrol.omniconsole;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.CRC32;


public final class OmniConsoleClassicalCodec {
    public static final String PREFIX = OmniConsoleClassicalLexicon.PREFIX;
    public static final String SUFFIX = OmniConsoleClassicalLexicon.SUFFIX;
    public static final int MAX_COMPRESSED_BYTES = 8192;
    public static final int MAX_TEXT_LENGTH = 120_000;
    private static final int MAX_STATES = 4096;
    private static final int BLOCK_SCALARS = 64;
    private static final int PACKET_HEADER = 16;

    private static final boolean[] IS_PUNCTUATION = new boolean[65536];
    private static final boolean[] IS_HAN_ALPHABET = new boolean[65536];
    private static final Map<String, Integer> OPENING_PERM_INDEX = new HashMap<>();
    private static final Map<Character, Integer> ENDING_PERM_INDEX = new HashMap<>();
    private static final String[] OPENING_CYCLE;
    private static final String[] ENDING_CYCLE;
    private static final String[] OPENING_PERM;
    private static final char[] ENDING_PERM;

    static {
        for (int i = 0; i < OmniConsoleClassicalLexicon.PUNCTUATION.length(); i++) {
            IS_PUNCTUATION[OmniConsoleClassicalLexicon.PUNCTUATION.charAt(i)] = true;
        }
        for (int i = 0; i < OmniConsoleClassicalLexicon.ALPHABET.length(); i++) {
            IS_HAN_ALPHABET[OmniConsoleClassicalLexicon.ALPHABET.charAt(i)] = true;
        }
        OPENING_CYCLE = OmniConsoleClassicalLexicon.OPENING_CYCLE.toArray(String[]::new);
        ENDING_CYCLE = OmniConsoleClassicalLexicon.ENDING_CYCLE.toArray(String[]::new);
        OPENING_PERM = OmniConsoleClassicalLexicon.OPENING_PERMUTATION.toArray(String[]::new);
        for (int i = 0; i < OPENING_PERM.length; i++) {
            OPENING_PERM_INDEX.put(OPENING_PERM[i], i);
        }
        ENDING_PERM = OmniConsoleClassicalLexicon.ENDING_PERMUTATION.toCharArray();
        for (int i = 0; i < ENDING_PERM.length; i++) {
            ENDING_PERM_INDEX.put(ENDING_PERM[i], i);
        }
    }

    private OmniConsoleClassicalCodec() {}

    /** Triggers lazy DFA/DP table construction (thread-safe via holder initialization). */
    public static void warmUp() {
        if (ModelHolder.INSTANCE == null) {
            throw new IllegalStateException("Classical codec model failed to initialize");
        }
    }

    /** Fast prefix check matching {@code 格致和谐，且听我言：} after skipping ASCII whitespace. */
    public static boolean looksLikeClassicalCode(String input) {
        if (input == null) return false;
        int i = 0;
        int len = input.length();
        while (i < len && isAsciiWhitespace(input.charAt(i))) i++;
        return input.startsWith(PREFIX, i);
    }


    public static String encodeBytes(byte[] gzipBytes) {
        if (gzipBytes == null) throw new IllegalArgumentException("分享码数据为空");
        if (gzipBytes.length > MAX_COMPRESSED_BYTES) {
            throw new IllegalArgumentException("配置体积超过分享码 8 KiB 上限");
        }
        CompiledModel m = ModelHolder.INSTANCE;
        byte[] packet = new byte[gzipBytes.length + PACKET_HEADER];
        writeUint32BE(packet, 0, gzipBytes.length);
        writeUint32BE(packet, 4, crc32(gzipBytes));
        System.arraycopy(OmniConsoleClassicalLexicon.MODEL_FINGERPRINT, 0, packet, 8, 8);
        System.arraycopy(gzipBytes, 0, packet, PACKET_HEADER, gzipBytes.length);

        List<BlockPlan> plan = layout(m, packet.length);
        StringBuilder body = new StringBuilder(plan.size() * BLOCK_SCALARS);
        int offset = 0;
        int blockIndex = 0;
        for (BlockPlan bp : plan) {
            BigInteger value = new BigInteger(1, packet, offset, bp.bytes);
            unrank(m, value, bp.chars, blockIndex++, body);
            offset += bp.bytes;
        }
        return PREFIX + applySurfacePermutation(body.toString(), false) + SUFFIX;
    }

    /** Decodes and verifies a Kongyiji classical Chinese share code back into the exact GZIP bytes. */
    public static byte[] decodeBytes(String input) {
        if (input == null || input.isEmpty()) {
            throw new IllegalArgumentException("分享码为空");
        }
        if (input.length() > MAX_TEXT_LENGTH) {
            throw new IllegalArgumentException("分享码超过 120,000 字符上限");
        }
        String canonical = stripAsciiWhitespace(input);
        if (!canonical.startsWith(PREFIX) || !canonical.endsWith(SUFFIX)
                || canonical.length() < PREFIX.length() + SUFFIX.length()) {
            throw new IllegalArgumentException("请保留完整开头「" + PREFIX + "」与结尾「" + SUFFIX + "」");
        }
        String body = canonical.substring(PREFIX.length(), canonical.length() - SUFFIX.length());
        if (body.isEmpty()) {
            throw new IllegalArgumentException("分享码正文为空");
        }
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (Character.isSurrogate(c)
                    || (!IS_PUNCTUATION[c] && Character.UnicodeScript.of(c) != Character.UnicodeScript.HAN)) {
                throw new IllegalArgumentException("正文第 " + (i + 1) + " 字「" + c + "」不是合法的汉字或中文标点");
            }
        }

        CompiledModel m = ModelHolder.INSTANCE;
        List<Integer> candidates = m.lengthIndex.get(body.length());
        if (candidates == null || candidates.isEmpty()) {
            throw new IllegalArgumentException("分享码字数不匹配，可能有缺字或多字");
        }

        char[] unpermuted = applySurfacePermutation(body, true).toCharArray();
        List<byte[]> successful = new ArrayList<>(1);
        IllegalArgumentException firstError = null;
        boolean dictionaryError = false;
        boolean crcError = false;

        for (int gzipLen : candidates) {
            try {
                List<BlockPlan> plan = layout(m, gzipLen + PACKET_HEADER);
                byte[] packet = new byte[gzipLen + PACKET_HEADER];
                int cp = 0;
                int bp = 0;
                int blockIndex = 0;
                for (BlockPlan blk : plan) {
                    BigInteger value = rank(m, unpermuted, cp, blk.chars, blockIndex++);
                    if (value.bitLength() > blk.bytes * 8) {
                        throw new IllegalArgumentException("分享码位于未分配的编码区间");
                    }
                    writeBigIntFixedBE(value, packet, bp, blk.bytes);
                    cp += blk.chars;
                    bp += blk.bytes;
                }
                long declaredLen = readUint32BE(packet, 0);
                if (declaredLen != gzipLen) {
                    continue;
                }
                if (!matchesFingerprint(packet, 8)) {
                    dictionaryError = true;
                    continue;
                }
                byte[] gzip = Arrays.copyOfRange(packet, PACKET_HEADER, packet.length);
                long expectedCrc = readUint32BE(packet, 4);
                if (crc32(gzip) != expectedCrc) {
                    crcError = true;
                    continue;
                }
                successful.add(gzip);
            } catch (IllegalArgumentException e) {
                if (firstError == null) firstError = e;
            }
        }

        if (successful.size() == 1) {
            return successful.get(0);
        }
        if (successful.size() > 1) {
            throw new IllegalArgumentException("分享码匹配多个数据封装，已拒绝导入");
        }
        if (crcError) {
            throw new IllegalArgumentException("校验失败：分享码中有汉字或标点被改动，请重新复制");
        }
        if (dictionaryError) {
            throw new IllegalArgumentException("分享码词库版本不匹配，无法导入");
        }
        if (firstError != null) {
            throw firstError;
        }
        throw new IllegalArgumentException("分享码长度或内容不匹配，请检查是否复制完整");
    }

    // ==================== Surface Permutation & Cyclic Edge Ordering ====================

    private static String applySurfacePermutation(String text, boolean inverse) {
        StringBuilder out = new StringBuilder(text.length());
        StringBuilder clause = new StringBuilder(16);
        int clauseNumber = 0;
        int sign = inverse ? -1 : 1;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (IS_PUNCTUATION[c]) {
                appendPermutedClause(out, clause, clauseNumber, sign);
                out.append(c);
                clause.setLength(0);
                clauseNumber++;
            } else {
                clause.append(c);
            }
        }
        if (!clause.isEmpty()) {
            appendPermutedClause(out, clause, clauseNumber, sign);
        }
        return out.toString();
    }

    private static void appendPermutedClause(StringBuilder out, StringBuilder clause, int clauseNumber, int sign) {
        int len = clause.length();
        if (len == 0) return;
        char[] chars = new char[len];
        clause.getChars(0, len, chars, 0);
        if (len >= 2) {
            String key = new String(chars, 0, 2);
            Integer idx = OPENING_PERM_INDEX.get(key);
            if (idx != null) {
                int target = Math.floorMod(idx + sign * 17 * clauseNumber, OPENING_PERM.length);
                String pair = OPENING_PERM[target];
                chars[0] = pair.charAt(0);
                chars[1] = pair.charAt(1);
            }
        }
        Integer endIdx = ENDING_PERM_INDEX.get(chars[len - 1]);
        if (endIdx != null) {
            int target = Math.floorMod(endIdx + sign * clauseNumber, ENDING_PERM.length);
            chars[len - 1] = ENDING_PERM[target];
        }
        out.append(chars);
    }

    private static int edgeStartIndex(DfaState st, char[] blockChars, int prefixLen, int blockIndex) {
        int edgeCount = st.edgeChars.length;
        if (edgeCount <= 1 || OPENING_CYCLE.length == 0) return 0;

        int clause = 0;
        int start = 0;
        for (int i = 0; i < prefixLen; i++) {
            if (IS_PUNCTUATION[blockChars[i]]) {
                clause++;
                start = i + 1;
            }
        }
        int seenLen = prefixLen - start;
        int position = blockIndex * 5 + clause;
        String word = OPENING_CYCLE[position % OPENING_CYCLE.length];

        char preferred = 0;
        if (seenLen < word.length()) {
            boolean matches = true;
            for (int i = 0; i < seenLen; i++) {
                if (blockChars[start + i] != word.charAt(i)) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                preferred = word.charAt(seenLen);
            }
        }
        if (preferred == 0 && st.canEnd && ENDING_CYCLE.length > 0) {
            String ending = ENDING_CYCLE[position % ENDING_CYCLE.length];
            int progress = 0;
            for (int n = 1; n < ending.length() && n <= seenLen; n++) {
                boolean match = true;
                int seenOff = prefixLen - n;
                for (int j = 0; j < n; j++) {
                    if (ending.charAt(j) != blockChars[seenOff + j]) {
                        match = false;
                        break;
                    }
                }
                if (match) progress = n;
            }
            preferred = ending.charAt(progress);
        }
        if (preferred == 0) return 0;
        int idx = Arrays.binarySearch(st.edgeChars, preferred);
        return idx > 0 ? idx : 0;
    }

    // ==================== Block Layout, Unranking & Ranking ====================

    private record BlockPlan(int bytes, int chars) {}

    private static List<BlockPlan> layout(CompiledModel m, int totalBytes) {
        List<BlockPlan> result = new ArrayList<>();
        int remaining = totalBytes;
        while (remaining > 0) {
            int n = Math.min(remaining, m.bytesPerBlock);
            int L = m.minLength[n];
            if (L <= 0 || L > BLOCK_SCALARS) {
                throw new IllegalStateException("区块容量不足");
            }
            result.add(new BlockPlan(n, L));
            remaining -= n;
        }
        return result;
    }

    private static void unrank(CompiledModel m, BigInteger value, int length, int blockIndex, StringBuilder out) {
        int q = 0;
        BigInteger n = value;
        char[] blockChars = new char[length];
        for (int pos = 0; pos < length; pos++) {
            int rem = length - pos - 1;
            DfaState st = m.states[q];
            int edgeCount = st.edgeChars.length;
            int startIdx = edgeStartIndex(st, blockChars, pos, blockIndex);
            BigInteger[] countRow = m.count[rem];
            boolean found = false;
            for (int k = 0; k < edgeCount; k++) {
                int idx = startIdx + k;
                if (idx >= edgeCount) idx -= edgeCount;
                int next = st.edgeTargets[idx];
                BigInteger amount = countRow[next];
                if (n.compareTo(amount) < 0) {
                    char ch = st.edgeChars[idx];
                    blockChars[pos] = ch;
                    q = next;
                    found = true;
                    break;
                }
                n = n.subtract(amount);
            }
            if (!found) {
                throw new IllegalStateException("分享码编码越界");
            }
        }
        if (!m.states[q].accept || n.signum() != 0) {
            throw new IllegalStateException("分享码编码未到达合法终态");
        }
        out.append(blockChars);
    }

    private static BigInteger rank(CompiledModel m, char[] allChars, int offset, int length, int blockIndex) {
        int q = 0;
        BigInteger n = BigInteger.ZERO;
        char[] blockChars = new char[length];
        for (int i = 0; i < length; i++) {
            char c = allChars[offset + i];
            int rem = length - i - 1;
            DfaState st = m.states[q];
            int edgeCount = st.edgeChars.length;
            int startIdx = edgeStartIndex(st, blockChars, i, blockIndex);
            BigInteger[] countRow = m.count[rem];
            boolean found = false;
            for (int k = 0; k < edgeCount; k++) {
                int idx = startIdx + k;
                if (idx >= edgeCount) idx -= edgeCount;
                if (st.edgeChars[idx] == c) {
                    q = st.edgeTargets[idx];
                    blockChars[i] = c;
                    found = true;
                    break;
                }
                n = n.add(countRow[st.edgeTargets[idx]]);
            }
            if (!found) {
                throw new IllegalArgumentException(
                        "分享码有误，正文第 " + (offset + i + 1) + " 字「" + c + "」不在合法位置");
            }
        }
        if (!m.states[q].accept) {
            throw new IllegalArgumentException("分享码未在合法句末结束");
        }
        return n;
    }

    // ==================== Lazy Compiled DFA & DP Model ====================

    private static final class ModelHolder {
        static final CompiledModel INSTANCE = compileModel();
    }

    private static final class NfaNode {
        final Map<Character, Integer> edges = new HashMap<>();
        final List<Integer> eps = new ArrayList<>();
        final List<Integer> any = new ArrayList<>();
    }

    private static final class DfaState {
        final int[] nfaSet;
        final int clauseLen;
        final boolean accept;
        final boolean canEnd;
        char[] edgeChars;
        int[] edgeTargets;
        int[] groupTargets;
        int[] groupMults;

        DfaState(int[] nfaSet, int clauseLen, boolean accept, boolean canEnd) {
            this.nfaSet = nfaSet;
            this.clauseLen = clauseLen;
            this.accept = accept;
            this.canEnd = canEnd;
        }
    }

    private static final class CompiledModel {
        final DfaState[] states;
        final BigInteger[][] count;
        final int bytesPerBlock;
        final int[] minLength;
        final Map<Integer, List<Integer>> lengthIndex;

        CompiledModel(DfaState[] states, BigInteger[][] count, int bytesPerBlock,
                      int[] minLength, Map<Integer, List<Integer>> lengthIndex) {
            this.states = states;
            this.count = count;
            this.bytesPerBlock = bytesPerBlock;
            this.minLength = minLength;
            this.lengthIndex = lengthIndex;
        }
    }

    private static CompiledModel compileModel() {
        List<NfaNode> nfa = new ArrayList<>();
        int start = addNode(nfa);
        int[] run = new int[8];
        for (int i = 0; i < 8; i++) run[i] = addNode(nfa);
        int punc = addNode(nfa);
        int terminal = addNode(nfa);
        int endingStart = addNode(nfa);

        nfa.get(terminal).eps.add(start);

        Set<Integer> endingNodes = new HashSet<>();
        endingNodes.add(endingStart);
        for (String word : ENDING_CYCLE) {
            int q = endingStart;
            for (int i = 0; i < word.length(); i++) {
                char c = word.charAt(i);
                Integer next = nfa.get(q).edges.get(c);
                if (next == null) {
                    next = addNode(nfa);
                    nfa.get(q).edges.put(c, next);
                }
                q = next;
                endingNodes.add(q);
            }
            nfa.get(q).eps.add(punc);
        }

        for (String word : OmniConsoleClassicalLexicon.WORDS) {
            if (word.length() < 2) continue;
            int q = start;
            for (int i = 0; i < word.length(); i++) {
                char c = word.charAt(i);
                Integer next = nfa.get(q).edges.get(c);
                if (next == null) {
                    next = addNode(nfa);
                    nfa.get(q).edges.put(c, next);
                }
                q = next;
            }
            nfa.get(q).eps.add(run[0]);
        }

        for (int i = 0; i < 7; i++) {
            nfa.get(run[i]).any.add(run[i + 1]);
        }
        for (int i = 1; i <= 7; i++) {
            nfa.get(run[i]).eps.add(endingStart);
            nfa.get(run[i]).eps.add(punc);
        }
        for (int i = 0; i < OmniConsoleClassicalLexicon.PUNCTUATION.length(); i++) {
            char c = OmniConsoleClassicalLexicon.PUNCTUATION.charAt(i);
            nfa.get(punc).edges.put(c, (c == '。' || c == '？') ? terminal : start);
        }

        // Precompute epsilon closure for every single NFA node to keep subset construction fast
        int nfaSize = nfa.size();
        int[][] singleClosure = new int[nfaSize][];
        for (int i = 0; i < nfaSize; i++) {
            singleClosure[i] = computeClosure(nfa, new int[]{i});
        }

        // Unique sorted BMP characters (alphabet + punctuation)
        Set<Character> charSet = new HashSet<>();
        for (int i = 0; i < OmniConsoleClassicalLexicon.ALPHABET.length(); i++) {
            charSet.add(OmniConsoleClassicalLexicon.ALPHABET.charAt(i));
        }
        for (int i = 0; i < OmniConsoleClassicalLexicon.PUNCTUATION.length(); i++) {
            charSet.add(OmniConsoleClassicalLexicon.PUNCTUATION.charAt(i));
        }
        char[] sortedChars = new char[charSet.size()];
        int ci = 0;
        for (char c : charSet) sortedChars[ci++] = c;
        Arrays.sort(sortedChars);

        List<DfaState> stateList = new ArrayList<>(2048);
        Map<StateKey, Integer> byKey = new HashMap<>(4096);
        internState(stateList, byKey, singleClosure[start], 0, terminal, endingNodes);

        boolean[] visited = new boolean[nfaSize];
        int[] nextBuf = new int[nfaSize];
        char[] tmpEdgeChars = new char[sortedChars.length];
        int[] tmpEdgeTargets = new int[sortedChars.length];

        for (int i = 0; i < stateList.size(); i++) {
            DfaState st = stateList.get(i);
            int edgeLen = 0;
            Map<Integer, Integer> groups = new LinkedHashMap<>();

            for (char c : sortedChars) {
                boolean isHan = IS_HAN_ALPHABET[c];
                if (isHan && st.clauseLen >= 9) continue;
                if (!isHan && st.clauseLen != 5 && st.clauseLen != 7 && st.clauseLen != 9) continue;

                int nextCount = 0;
                for (int id : st.nfaSet) {
                    NfaNode node = nfa.get(id);
                    Integer target = node.edges.get(c);
                    if (target != null) {
                        for (int cl : singleClosure[target]) {
                            if (!visited[cl]) {
                                visited[cl] = true;
                                nextBuf[nextCount++] = cl;
                            }
                        }
                    }
                    if (isHan && !node.any.isEmpty()) {
                        for (int anyTarget : node.any) {
                            for (int cl : singleClosure[anyTarget]) {
                                if (!visited[cl]) {
                                    visited[cl] = true;
                                    nextBuf[nextCount++] = cl;
                                }
                            }
                        }
                    }
                }
                if (nextCount == 0) continue;

                int[] closed = Arrays.copyOf(nextBuf, nextCount);
                for (int k = 0; k < nextCount; k++) visited[nextBuf[k]] = false;
                Arrays.sort(closed);

                int targetState = internState(stateList, byKey, closed, isHan ? st.clauseLen + 1 : 0, terminal, endingNodes);
                tmpEdgeChars[edgeLen] = c;
                tmpEdgeTargets[edgeLen] = targetState;
                edgeLen++;
                groups.merge(targetState, 1, Integer::sum);
            }

            st.edgeChars = Arrays.copyOf(tmpEdgeChars, edgeLen);
            st.edgeTargets = Arrays.copyOf(tmpEdgeTargets, edgeLen);
            st.groupTargets = new int[groups.size()];
            st.groupMults = new int[groups.size()];
            int gi = 0;
            for (var e : groups.entrySet()) {
                st.groupTargets[gi] = e.getKey();
                st.groupMults[gi] = e.getValue();
                gi++;
            }
        }

        DfaState[] states = stateList.toArray(DfaState[]::new);
        int stateCount = states.length;
        BigInteger[][] count = new BigInteger[BLOCK_SCALARS + 1][stateCount];
        for (int q = 0; q < stateCount; q++) {
            count[0][q] = states[q].accept ? BigInteger.ONE : BigInteger.ZERO;
        }
        for (int len = 1; len <= BLOCK_SCALARS; len++) {
            BigInteger[] prev = count[len - 1];
            BigInteger[] cur = count[len];
            for (int q = 0; q < stateCount; q++) {
                DfaState st = states[q];
                BigInteger sum = BigInteger.ZERO;
                for (int g = 0; g < st.groupTargets.length; g++) {
                    BigInteger child = prev[st.groupTargets[g]];
                    if (child.signum() != 0) {
                        int mult = st.groupMults[g];
                        sum = sum.add(mult == 1 ? child : child.multiply(BigInteger.valueOf(mult)));
                    }
                }
                cur[q] = sum;
            }
        }

        BigInteger cap64 = count[BLOCK_SCALARS][0];
        int capBits = cap64.signum() == 0 ? 0 : cap64.bitLength() - 1;
        int bytesPerBlock = capBits / 8;
        if (bytesPerBlock < 1) {
            throw new IllegalStateException("句法容量不足");
        }

        int[] minLength = new int[bytesPerBlock + 1];
        minLength[0] = 0;
        for (int n = 1; n < bytesPerBlock; n++) {
            BigInteger threshold = BigInteger.ONE.shiftLeft(n * 8);
            int L = 1;
            while (L <= BLOCK_SCALARS && count[L][0].compareTo(threshold) < 0) L++;
            minLength[n] = L;
        }
        minLength[bytesPerBlock] = BLOCK_SCALARS;

        Map<Integer, List<Integer>> lengthIndex = new HashMap<>();
        for (int n = 0; n <= MAX_COMPRESSED_BYTES; n++) {
            int total = n + PACKET_HEADER;
            int bodyLen = (total / bytesPerBlock) * BLOCK_SCALARS + minLength[total % bytesPerBlock];
            lengthIndex.computeIfAbsent(bodyLen, k -> new ArrayList<>(2)).add(n);
        }
        return new CompiledModel(states, count, bytesPerBlock, minLength, lengthIndex);
    }

    private static final class StateKey {
        final int[] set;
        final int len;
        final int hash;

        StateKey(int[] set, int len) {
            this.set = set;
            this.len = len;
            this.hash = 31 * Arrays.hashCode(set) + len;
        }

        @Override
        public int hashCode() { return hash; }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof StateKey other)) return false;
            return len == other.len && Arrays.equals(set, other.set);
        }
    }

    private static int internState(List<DfaState> states, Map<StateKey, Integer> byKey,
                                   int[] set, int clauseLen, int terminal, Set<Integer> endingNodes) {
        StateKey key = new StateKey(set, clauseLen);
        Integer existing = byKey.get(key);
        if (existing != null) return existing;
        if (states.size() >= MAX_STATES) {
            throw new IllegalStateException("句法确定化超过状态上限");
        }
        boolean accept = Arrays.binarySearch(set, terminal) >= 0;
        boolean canEnd = false;
        for (int q : set) {
            if (endingNodes.contains(q)) {
                canEnd = true;
                break;
            }
        }
        int id = states.size();
        states.add(new DfaState(set, clauseLen, accept, canEnd));
        byKey.put(key, id);
        return id;
    }

    private static int addNode(List<NfaNode> nfa) {
        int id = nfa.size();
        nfa.add(new NfaNode());
        return id;
    }

    private static int[] computeClosure(List<NfaNode> nfa, int[] seeds) {
        boolean[] seen = new boolean[nfa.size()];
        int[] queue = new int[nfa.size()];
        int tail = 0;
        for (int s : seeds) {
            if (!seen[s]) {
                seen[s] = true;
                queue[tail++] = s;
            }
        }
        for (int head = 0; head < tail; head++) {
            for (int next : nfa.get(queue[head]).eps) {
                if (!seen[next]) {
                    seen[next] = true;
                    queue[tail++] = next;
                }
            }
        }
        int[] out = Arrays.copyOf(queue, tail);
        Arrays.sort(out);
        return out;
    }

    // ==================== Byte / Bit Helpers ====================

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r';
    }

    private static String stripAsciiWhitespace(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!isAsciiWhitespace(c)) sb.append(c);
        }
        return sb.toString();
    }

    private static long crc32(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return crc.getValue();
    }

    private static void writeUint32BE(byte[] buf, int off, long val) {
        buf[off] = (byte) ((val >>> 24) & 0xFF);
        buf[off + 1] = (byte) ((val >>> 16) & 0xFF);
        buf[off + 2] = (byte) ((val >>> 8) & 0xFF);
        buf[off + 3] = (byte) (val & 0xFF);
    }

    private static long readUint32BE(byte[] buf, int off) {
        return ((long) (buf[off] & 0xFF) << 24)
                | ((long) (buf[off + 1] & 0xFF) << 16)
                | ((long) (buf[off + 2] & 0xFF) << 8)
                | (long) (buf[off + 3] & 0xFF);
    }

    private static boolean matchesFingerprint(byte[] packet, int off) {
        byte[] fp = OmniConsoleClassicalLexicon.MODEL_FINGERPRINT;
        for (int i = 0; i < 8; i++) {
            if (packet[off + i] != fp[i]) return false;
        }
        return true;
    }

    private static void writeBigIntFixedBE(BigInteger value, byte[] dst, int off, int len) {
        byte[] raw = value.toByteArray();
        int srcOff = (raw.length > len && raw[0] == 0) ? 1 : 0;
        int copyLen = Math.min(len, raw.length - srcOff);
        int dstStart = off + len - copyLen;
        Arrays.fill(dst, off, dstStart, (byte) 0);
        System.arraycopy(raw, srcOff, dst, dstStart, copyLen);
    }
}
