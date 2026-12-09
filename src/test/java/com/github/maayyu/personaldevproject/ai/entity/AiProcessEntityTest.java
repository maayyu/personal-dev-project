package com.github.maayyu.personaldevproject.ai.entity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import com.github.maayyu.personaldevproject.PostgresTestConfiguration;
import com.github.maayyu.personaldevproject.ai.dto.ProposedMemoAssignment;
import com.github.maayyu.personaldevproject.ai.dto.ProposedOrganization;
import com.github.maayyu.personaldevproject.ai.dto.ProposedResult;
import com.github.maayyu.personaldevproject.memo.entity.Memo;
import com.github.maayyu.personaldevproject.organization.entity.Organization;
import com.github.maayyu.personaldevproject.user.entity.User;
import com.github.maayyu.personaldevproject.user.repository.UserRepository;

import jakarta.persistence.EntityManager;

@DataJpaTest(showSql = false)
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestConfiguration.class)
public class AiProcessEntityTest {

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private UserRepository userRepository;

    @ParameterizedTest // DB設計§5.5・AiProcessService設計§6.1：両種別の基本マッピングと生成時の状態を確認する。
    @EnumSource(value = AiProcessType.class, names = { "INITIAL", "REORGANIZE" })
    void testSaveAndRetrieveAiProcess(AiProcessType processType) {
        // ① 前提データのINSERTを完了し、AiProcessの保存処理と分ける。
        User user = saveUser();
        Memo memo = saveMemo(user);
        entityManager.flush();
        Long memoId = memo.getId();

        // ② 生成直後はPROCESSINGで、DB生成日時や未設定の任意項目はnull。
        AiProcess process = new AiProcess(memo, processType);
        assertThat(process.getId()).isNull();
        assertThat(process.getMemo()).isSameAs(memo);
        assertThat(process.getProcessType()).isEqualTo(processType);
        assertThat(process.getStatus()).isEqualTo(AiProcessStatus.PROCESSING);
        assertThat(process.getCreatedAt()).isNull();
        assertThat(process.getUpdatedAt()).isNull();
        assertThat(process.getProposedResult()).isNull();
        assertThat(process.getProposedAt()).isNull();
        assertThat(process.getErrorMessage()).isNull();
        assertThat(process.getStartedAt()).isNull();
        assertThat(process.getCompletedAt()).isNull();

        // ③ JVM時計と混在させず、DB時刻でINSERT前後を挟む。
        Instant beforeInsert = databaseClock();
        entityManager.persist(process);
        entityManager.flush();
        Instant afterInsert = databaseClock();
        Long processId = process.getId();
        assertThat(processId).isNotNull().isPositive();

        // ④ clear前にも日時を確認し、@GeneratedによるDB生成値の取得を検証する。
        Instant createdAt = process.getCreatedAt();
        Instant updatedAt = process.getUpdatedAt();
        assertThat(createdAt).isNotNull().isBetween(beforeInsert, afterInsert);
        assertThat(updatedAt).isNotNull().isBetween(beforeInsert, afterInsert);
        assertThat(createdAt.getNano() % 1_000).isZero();
        assertThat(updatedAt.getNano() % 1_000).isZero();

        // ⑤ Enumは文字列で保存され、提案全体はJSON nullではなくSQL NULLであることを確認する。
        Map<String, Object> stored = jdbcTemplate.queryForMap("""
                SELECT id, memo_id, process_type, status,
                       proposed_result IS NULL AS proposed_result_is_null,
                       proposed_at, error_message, started_at, completed_at
                FROM ai_processes
                WHERE id = ?
                """, processId);
        assertThat(stored)
                .containsEntry("id", processId)
                .containsEntry("memo_id", memoId)
                .containsEntry("process_type", processType.name())
                .containsEntry("status", "PROCESSING")
                .containsEntry("proposed_result_is_null", true)
                .containsEntry("proposed_at", null)
                .containsEntry("error_message", null)
                .containsEntry("started_at", null)
                .containsEntry("completed_at", null);

        Instant dbCreatedAt = jdbcTemplate.queryForObject(
                "SELECT created_at FROM ai_processes WHERE id = ?",
                OffsetDateTime.class, processId).toInstant();
        Instant dbUpdatedAt = jdbcTemplate.queryForObject(
                "SELECT updated_at FROM ai_processes WHERE id = ?",
                OffsetDateTime.class, processId).toInstant();
        assertThat(createdAt).isEqualTo(dbCreatedAt);
        assertThat(updatedAt).isEqualTo(dbUpdatedAt);

        // ⑥ 永続化コンテキストをクリアし、メモリ上の値ではなくDBから復元した内容を検証する。
        entityManager.clear();
        AiProcess retrieved = entityManager.find(AiProcess.class, processId);
        assertThat(retrieved).isNotNull().isNotSameAs(process);
        assertThat(retrieved.getId()).isEqualTo(processId);
        assertThat(retrieved.getMemo()).isNotNull();
        assertThat(retrieved.getMemo().getId()).isEqualTo(memoId);
        assertThat(retrieved.getProcessType()).isEqualTo(processType);
        assertThat(retrieved.getStatus()).isEqualTo(AiProcessStatus.PROCESSING);
        assertThat(retrieved.getCreatedAt()).isEqualTo(createdAt);
        assertThat(retrieved.getUpdatedAt()).isEqualTo(updatedAt);
        assertThat(retrieved.getProposedResult()).isNull();
        assertThat(retrieved.getProposedAt()).isNull();
        assertThat(retrieved.getErrorMessage()).isNull();
        assertThat(retrieved.getStartedAt()).isNull();
        assertThat(retrieved.getCompletedAt()).isNull();
    }

    @Test // DB設計§10.2：専用SEQUENCEによるINSERT前採番と、異なる処理への別ID付与を確認する。
    void testAllocateAiProcessIdsFromSequenceBeforeInsert() {
        User user = saveUser();
        Memo memo = saveMemo(user);
        entityManager.flush();

        // ① 採番に対象を絞り、同じMemoにINITIALの処理を2件準備する。
        AiProcess first = new AiProcess(memo, AiProcessType.INITIAL);
        entityManager.persist(first);
        Long firstId = first.getId();
        assertThat(firstId).isNotNull().isPositive();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT currval('ai_processes_id_seq')", Long.class)).isEqualTo(firstId);
        assertThat(countAiProcessRows(firstId)).isZero();

        AiProcess second = new AiProcess(memo, AiProcessType.INITIAL);
        entityManager.persist(second);
        Long secondId = second.getId();
        // SEQUENCEはロールバックでも消費されるため、開始値や欠番のない連番は要求しない。
        assertThat(secondId).isNotNull().isPositive().isNotEqualTo(firstId);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT currval('ai_processes_id_seq')", Long.class)).isEqualTo(secondId);
        assertThat(countAiProcessRows(firstId)).isZero();
        assertThat(countAiProcessRows(secondId)).isZero();

        // ② flushで初めて対象行が保存され、clear後にも同じIDで取得できる。
        entityManager.flush();
        assertThat(countAiProcessRows(firstId)).isEqualTo(1L);
        assertThat(countAiProcessRows(secondId)).isEqualTo(1L);
        entityManager.clear();

        AiProcess retrievedFirst = entityManager.find(AiProcess.class, firstId);
        AiProcess retrievedSecond = entityManager.find(AiProcess.class, secondId);
        assertThat(retrievedFirst).isNotNull().isNotSameAs(first);
        assertThat(retrievedSecond).isNotNull().isNotSameAs(second);
        assertThat(retrievedFirst.getId()).isEqualTo(firstId);
        assertThat(retrievedSecond.getId()).isEqualTo(secondId);
    }

    // グループB：nullableな関連と、DBによるMemo削除時の関連解除。
    @Test
    void testSaveAndRetrieveAiProcessWithoutMemo() {
        // DBのNULL許容の確認であり、Memoなしでの業務上のAI開始を許可するテストではない。
        AiProcess process = new AiProcess(null, AiProcessType.INITIAL);
        entityManager.persist(process);
        entityManager.flush();
        Long processId = process.getId();

        assertThat(countAiProcessRows(processId)).isEqualTo(1L);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT memo_id IS NULL FROM ai_processes WHERE id = ?",
                Boolean.class, processId)).isTrue();

        entityManager.clear();
        AiProcess retrieved = entityManager.find(AiProcess.class, processId);
        assertThat(retrieved).isNotNull().isNotSameAs(process);
        assertThat(retrieved.getId()).isEqualTo(processId);
        assertThat(retrieved.getMemo()).isNull();
    }

    @Test // DB設計§5.5・Memo設計§4.4：関連だけをNULLにし、複数の処理履歴を保持する。
    void testDeleteMemoSetsNullAndPreservesAiProcesses() {
        User user = saveUser();
        Memo memo = saveMemo(user);
        AiProcess failed = new AiProcess(memo, AiProcessType.INITIAL);
        AiProcess processing = new AiProcess(memo, AiProcessType.REORGANIZE);
        entityManager.persist(failed);
        entityManager.persist(processing);
        entityManager.flush();
        Long memoId = memo.getId();
        Long failedId = failed.getId();
        Long processingId = processing.getId();

        // 状態遷移をテストするのではなく、削除後にも保持される非NULLの前提データを用意する。
        Instant startedAt = databaseClock();
        Instant completedAt = databaseClock();
        String errorMessage = "test failure for retained history";
        int updated = jdbcTemplate.update("""
                UPDATE ai_processes
                SET status = 'FAILED', error_message = ?, started_at = ?, completed_at = ?,
                    updated_at = clock_timestamp()
                WHERE id = ?
                """, errorMessage, startedAt.atOffset(ZoneOffset.UTC),
                completedAt.atOffset(ZoneOffset.UTC), failedId);
        assertThat(updated).isEqualTo(1);

        Map<String, Object> failedBefore = aiProcessSnapshot(failedId);
        Map<String, Object> processingBefore = aiProcessSnapshot(processingId);
        assertThat(failedBefore).containsEntry("status", "FAILED")
                .containsEntry("error_message", errorMessage);
        assertThat(failedBefore.get("started_at")).isNotNull();
        assertThat(failedBefore.get("completed_at")).isNotNull();
        assertThat(processingBefore).containsEntry("status", "PROCESSING");
        for (Long processId : List.of(failedId, processingId)) {
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT memo_id FROM ai_processes WHERE id = ?",
                    Long.class, processId)).isEqualTo(memoId);
        }

        // JDBCで更新したEntityや参照元を切り離し、MemoのDELETEだけをJPAから発行する。
        entityManager.clear();
        entityManager.remove(entityManager.find(Memo.class, memoId));
        entityManager.flush();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM memos WHERE id = ?", Long.class, memoId)).isZero();
        for (Long processId : List.of(failedId, processingId)) {
            assertThat(countAiProcessRows(processId)).isEqualTo(1L);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT memo_id IS NULL FROM ai_processes WHERE id = ?",
                    Boolean.class, processId)).isTrue();
        }
        // V1のFKはmemo_idのみを変更する。updated_atやstatusのService更新とは区別する。
        assertThat(aiProcessSnapshot(failedId)).isEqualTo(failedBefore);
        assertThat(aiProcessSnapshot(processingId)).isEqualTo(processingBefore);

        entityManager.clear();
        assertThat(entityManager.find(Memo.class, memoId)).isNull();
        AiProcess retrievedFailed = entityManager.find(AiProcess.class, failedId);
        AiProcess retrievedProcessing = entityManager.find(AiProcess.class, processingId);
        assertThat(retrievedFailed).isNotNull();
        assertThat(retrievedProcessing).isNotNull();
        assertThat(retrievedFailed.getMemo()).isNull();
        assertThat(retrievedProcessing.getMemo()).isNull();
        assertThat(retrievedFailed.getStatus()).isEqualTo(AiProcessStatus.FAILED);
        assertThat(retrievedFailed.getErrorMessage()).isEqualTo(errorMessage);
        assertThat(retrievedFailed.getStartedAt()).isEqualTo(startedAt);
        assertThat(retrievedFailed.getCompletedAt()).isEqualTo(completedAt);
        // 削除単独ではCANCELLEDにしない。遅延AI応答の反映処理はServiceの別テストで扱う。
        assertThat(retrievedProcessing.getStatus()).isEqualTo(AiProcessStatus.PROCESSING);
    }

    // グループC：AiResultService設計§13.1のDTO構造と、提案判断後のSQL NULL化。
    @Test
    void testSaveRetrieveAndClearProposedResultThroughHibernate() {
        User user = saveUser();
        Memo memo = saveMemo(user);
        Organization existingOrganization = new Organization(user, null, "既存の技術", "既存の技術");
        entityManager.persist(existingOrganization);
        entityManager.flush();

        ProposedOrganization newChild = new ProposedOrganization(
                "new-child", null, "新しい分類", List.of());
        ProposedOrganization existingRoot = new ProposedOrganization(
                "existing-root", existingOrganization.getId(), "既存の技術", List.of(newChild));
        ProposedResult proposal = new ProposedResult(List.of(existingRoot), List.of(
                new ProposedMemoAssignment("existing-root"), new ProposedMemoAssignment("new-child")));
        Instant proposedAt = databaseClock();
        AiProcess process = new AiProcess(memo, AiProcessType.REORGANIZE);

        // Reflectionはテスト用の整合した状態準備だけに使い、Serviceの状態遷移を代替しない。
        ReflectionTestUtils.setField(process, "status", AiProcessStatus.COMPLETED);
        ReflectionTestUtils.setField(process, "proposedAt", proposedAt);
        ReflectionTestUtils.setField(process, "proposedResult", proposal);
        entityManager.persist(process);
        entityManager.flush();
        Long processId = process.getId();

        // JSONB同士の等価比較なので、プロパティ順序や空白には依存しない。
        // 階層、既存ID、新規IDのJSON null、nodeKeyと複数assignmentsをDBでも確認する。
        String expectedJson = """
                {
                  "organizations": [{
                    "nodeKey": "existing-root", "organizationId": %d, "name": "既存の技術",
                    "children": [{
                      "nodeKey": "new-child", "organizationId": null,
                      "name": "新しい分類", "children": []
                    }]
                  }],
                  "assignments": [{"nodeKey": "existing-root"}, {"nodeKey": "new-child"}]
                }
                """.formatted(existingOrganization.getId());
        assertThat(jdbcTemplate.queryForObject("""
                SELECT jsonb_typeof(proposed_result) = 'object'
                       AND proposed_result = CAST(? AS jsonb)
                FROM ai_processes WHERE id = ?
                """, Boolean.class, expectedJson, processId)).isTrue();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT proposed_at FROM ai_processes WHERE id = ?",
                OffsetDateTime.class, processId).toInstant()).isEqualTo(proposedAt);

        entityManager.clear();
        AiProcess retrieved = entityManager.find(AiProcess.class, processId);
        assertThat(retrieved).isNotNull().isNotSameAs(process);
        // recordの等価性は、内側のrecordとListの値にも及ぶ。
        assertThat(retrieved.getProposedResult()).isEqualTo(proposal);
        assertThat(retrieved.getProposedAt()).isEqualTo(proposedAt);
        assertThat(retrieved.getProcessType()).isEqualTo(AiProcessType.REORGANIZE);
        assertThat(retrieved.getStatus()).isEqualTo(AiProcessStatus.COMPLETED);

        // 直接SQLで消さず、管理中EntityのJava nullをHibernateのUPDATEで反映する。
        ReflectionTestUtils.setField(retrieved, "proposedResult", null);
        entityManager.flush();
        assertThat(jdbcTemplate.queryForMap("""
                SELECT proposed_result IS NULL AS proposal_is_sql_null, process_type, status
                FROM ai_processes WHERE id = ?
                """, processId))
                .containsEntry("proposal_is_sql_null", true)
                .containsEntry("process_type", "REORGANIZE")
                .containsEntry("status", "COMPLETED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT proposed_at FROM ai_processes WHERE id = ?",
                OffsetDateTime.class, processId).toInstant()).isEqualTo(proposedAt);

        entityManager.clear();
        AiProcess cleared = entityManager.find(AiProcess.class, processId);
        assertThat(cleared).isNotNull().isNotSameAs(retrieved);
        assertThat(cleared.getProposedResult()).isNull();
        assertThat(cleared.getProposedAt()).isEqualTo(proposedAt);
        assertThat(cleared.getProcessType()).isEqualTo(AiProcessType.REORGANIZE);
        assertThat(cleared.getStatus()).isEqualTo(AiProcessStatus.COMPLETED);
        // ここではマッピングを検証する。条件付きUPDATEやupdated_at更新はService実装の対象。
    }

    // グループD：V1のDB制約を直接検証する。業務上の状態遷移や件数上限は検証しない。
    @ParameterizedTest
    @CsvSource({
            "process_type, UNKNOWN, chk_ai_processes_type",
            "status, UNKNOWN, chk_ai_processes_status"
    })
    void testRejectUndefinedEnumValue(String column, String value, String constraintName) {
        String processType = column.equals("process_type") ? value : "INITIAL";
        String status = column.equals("status") ? value : "COMPLETED";
        assertPostgresConstraint("23514", constraintName,
                () -> insertAiProcess(null, processType, status));
    }

    @ParameterizedTest // proposed_resultはSQL NULLにして、提案日時のscope制約だけを違反させる。
    @CsvSource({
            "INITIAL, PROCESSING", "INITIAL, COMPLETED", "INITIAL, FAILED", "INITIAL, CANCELLED",
            "REORGANIZE, PROCESSING", "REORGANIZE, FAILED", "REORGANIZE, CANCELLED"
    })
    void testRejectProposedAtOutsideCompletedReorganization(String processType, String status) {
        assertPostgresConstraint("23514", "chk_ai_processes_proposed_at_scope",
                () -> jdbcTemplate.update("""
                        INSERT INTO ai_processes (process_type, status, proposed_at)
                        VALUES (?, ?, clock_timestamp())
                        """, processType, status));
    }

    @Test // REORGANIZE・COMPLETEDでも、非NULLの提案にはproposed_atが必須。
    void testRejectProposalWithoutProposedAt() {
        assertPostgresConstraint("23514", "chk_ai_processes_proposal_payload",
                () -> jdbcTemplate.update("""
                        INSERT INTO ai_processes (process_type, status, proposed_result)
                        VALUES ('REORGANIZE', 'COMPLETED', '{}'::jsonb)
                        """));
    }

    @ParameterizedTest
    @ValueSource(strings = { "[]", "\"text\"", "123", "true", "null" })
    void testRejectNonObjectProposal(String json) {
        // 全入力は構文上正しいJSON。JSON nullもSQL NULLとは別の非オブジェクト値として拒否する。
        assertPostgresConstraint("23514", "chk_ai_processes_proposal_payload",
                () -> jdbcTemplate.update("""
                        INSERT INTO ai_processes (process_type, status, proposed_result, proposed_at)
                        VALUES ('REORGANIZE', 'COMPLETED', CAST(? AS jsonb), clock_timestamp())
                        """, json));
    }

    @Test
    void testRejectDuplicateProcessingReorganizationForSameMemo() {
        User user = saveUser();
        Memo memo = saveMemo(user);
        entityManager.flush();
        Long firstId = insertAiProcess(memo.getId(), "REORGANIZE", "PROCESSING");
        assertThat(countAiProcessRows(firstId)).isEqualTo(1L);

        assertPostgresConstraint("23505", "uq_ai_processes_reorganize_processing",
                () -> insertAiProcess(memo.getId(), "REORGANIZE", "PROCESSING"));
    }

    @Test
    void testSaveProcessingReorganizationsForDifferentMemos() {
        User user = saveUser();
        Memo firstMemo = saveMemo(user);
        Memo secondMemo = saveMemo(user);
        entityManager.flush();
        Long firstId = insertAiProcess(firstMemo.getId(), "REORGANIZE", "PROCESSING");
        Long secondId = insertAiProcess(secondMemo.getId(), "REORGANIZE", "PROCESSING");

        assertThat(firstId).isNotEqualTo(secondId);
        assertThat(countAiProcessRows(firstId)).isEqualTo(1L);
        assertThat(countAiProcessRows(secondId)).isEqualTo(1L);
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM ai_processes
                WHERE process_type = 'REORGANIZE' AND status = 'PROCESSING' AND memo_id IN (?, ?)
                """, Long.class, firstMemo.getId(), secondMemo.getId())).isEqualTo(2L);
    }

    @ParameterizedTest
    @EnumSource(value = AiProcessStatus.class, names = { "COMPLETED", "FAILED", "CANCELLED" })
    void testSaveMultipleTerminalReorganizationHistories(AiProcessStatus status) {
        User user = saveUser();
        Memo memo = saveMemo(user);
        entityManager.flush();
        // 終端状態は部分一意インデックスの対象外。COMPLETEDは提案判断済みの履歴を用意する。
        for (int i = 0; i < 2; i++) {
            assertThat(jdbcTemplate.update("""
                    INSERT INTO ai_processes (memo_id, process_type, status, proposed_at)
                    VALUES (?, 'REORGANIZE', ?,
                            CASE WHEN ? = 'COMPLETED' THEN clock_timestamp() ELSE NULL END)
                    """, memo.getId(), status.name(), status.name())).isEqualTo(1);
        }
        assertThat(jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM ai_processes
                WHERE memo_id = ? AND process_type = 'REORGANIZE' AND status = ?
                """, Long.class, memo.getId(), status.name())).isEqualTo(2L);
    }

    @ParameterizedTest
    @ValueSource(strings = { "id", "process_type", "status", "created_at", "updated_at" })
    void testRejectNullRequiredColumn(String column) {
        Long processId = insertAiProcess(null, "INITIAL", "COMPLETED");
        // SQL識別子には上記ValueSourceの固定値だけを使用し、DEFAULTを持つ列にも明示的NULLを渡す。
        PSQLException error = assertPostgresError("23502",
                () -> jdbcTemplate.update("UPDATE ai_processes SET " + column + " = NULL WHERE id = ?",
                        processId));
        assertThat(error.getServerErrorMessage()).isNotNull();
        assertThat(error.getServerErrorMessage().getColumn()).isEqualTo(column);
    }

    @Test
    void testRejectDuplicateAiProcessId() {
        Long processId = insertAiProcess(null, "INITIAL", "COMPLETED");
        assertPostgresConstraint("23505", "pk_ai_processes",
                () -> jdbcTemplate.update("""
                        INSERT INTO ai_processes (id, process_type, status)
                        VALUES (?, 'INITIAL', 'COMPLETED')
                        """, processId));
    }

    @Test
    void testRejectNonexistentMemo() {
        // SEQUENCEだけを消費して、既存のMemoと衝突しない未使用IDを用意する。
        Long missingMemoId = jdbcTemplate.queryForObject("SELECT nextval('memos_id_seq')", Long.class);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM memos WHERE id = ?", Long.class, missingMemoId)).isZero();
        assertPostgresConstraint("23503", "fk_ai_processes_memo",
                () -> insertAiProcess(missingMemoId, "INITIAL", "COMPLETED"));
    }

    @Test
    void testSaveMaximumLengthErrorMessage() {
        // VARCHAR(500)はバイト数ではなく文字数。日本語500文字も保存できる。
        String errorMessage = "技".repeat(500);
        Long processId = jdbcTemplate.queryForObject("""
                INSERT INTO ai_processes (process_type, status, error_message)
                VALUES ('INITIAL', 'FAILED', ?) RETURNING id
                """, Long.class, errorMessage);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT error_message FROM ai_processes WHERE id = ?",
                String.class, processId)).isEqualTo(errorMessage);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT char_length(error_message) FROM ai_processes WHERE id = ?",
                Integer.class, processId)).isEqualTo(500);
    }

    @Test
    void testRejectTooLongErrorMessage() {
        // 型の長さ制限違反には独自の制約名がないため、SQLSTATE 22001で確認する。
        assertPostgresError("22001", () -> jdbcTemplate.update("""
                INSERT INTO ai_processes (process_type, status, error_message)
                VALUES ('INITIAL', 'FAILED', ?)
                """, "技".repeat(501)));
    }

    @ParameterizedTest
    @ValueSource(strings = { "process_type", "status" })
    void testRejectTooLongEnumColumn(String column) {
        // 21文字の定義済みEnumは存在しない。ここではCHECKに先行するVARCHAR(20)の型変換を確認する。
        String processType = column.equals("process_type") ? "X".repeat(21) : "INITIAL";
        String status = column.equals("status") ? "X".repeat(21) : "COMPLETED";
        assertPostgresError("22001", () -> insertAiProcess(null, processType, status));
    }

    private Long insertAiProcess(Long memoId, String processType, String status) {
        // グループDの前提・操作用。JPAの型検査を通さず、V1の制約そのものを検証する。
        return jdbcTemplate.queryForObject("""
                INSERT INTO ai_processes (memo_id, process_type, status)
                VALUES (?, ?, ?) RETURNING id
                """, Long.class, memoId, processType, status);
    }

    private PSQLException assertPostgresError(String sqlState, Executable operation) {
        // 各テスト・パラメータ化ケースは独立したトランザクション。違反後はDBへ再アクセスしない。
        DataIntegrityViolationException error = assertThrows(DataIntegrityViolationException.class, operation);
        Throwable cause = error.getMostSpecificCause();
        assertThat(cause).isInstanceOf(PSQLException.class);
        PSQLException sqlError = (PSQLException) cause;
        assertThat(sqlError.getSQLState()).isEqualTo(sqlState);
        return sqlError;
    }

    private void assertPostgresConstraint(String sqlState, String constraintName, Executable operation) {
        PSQLException error = assertPostgresError(sqlState, operation);
        assertThat(error.getServerErrorMessage()).isNotNull();
        assertThat(error.getServerErrorMessage().getConstraint()).isEqualTo(constraintName);
    }

    private Map<String, Object> aiProcessSnapshot(Long processId) {
        // 比較対象はmemo_id以外の全カラム。JSONBもJDBC固有オブジェクトではなく値で比較する。
        return jdbcTemplate.queryForMap("""
                SELECT id, process_type, status, proposed_result::text AS proposed_result,
                       proposed_at, error_message, created_at, started_at, completed_at, updated_at
                FROM ai_processes WHERE id = ?
                """, processId);
    }

    private User saveUser() {
        return userRepository.save(new User("ai-process-test@example.test", "test-password-hash"));
    }

    private Memo saveMemo(User user) {
        Memo memo = new Memo(user, "Javaの学習", "Spring Bootについて学習");
        entityManager.persist(memo);
        return memo;
    }

    private Instant databaseClock() {
        return jdbcTemplate.queryForObject(
                "SELECT clock_timestamp()", OffsetDateTime.class).toInstant();
    }

    private long countAiProcessRows(Long processId) {
        // JPAクエリの自動flushを避け、同じトランザクションでINSERT前の行数を確認する。
        return jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai_processes WHERE id = ?", Long.class, processId);
    }
}
