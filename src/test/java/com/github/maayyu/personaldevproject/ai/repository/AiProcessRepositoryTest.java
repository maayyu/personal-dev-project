package com.github.maayyu.personaldevproject.ai.repository;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import com.github.maayyu.personaldevproject.PostgresTestConfiguration;
import com.github.maayyu.personaldevproject.ai.entity.AiProcess;
import com.github.maayyu.personaldevproject.ai.entity.AiProcessStatus;
import com.github.maayyu.personaldevproject.ai.entity.AiProcessType;
import com.github.maayyu.personaldevproject.memo.entity.Memo;
import com.github.maayyu.personaldevproject.user.entity.User;
import com.github.maayyu.personaldevproject.user.repository.UserRepository;

import jakarta.persistence.EntityManager;

@DataJpaTest(showSql = false)
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(PostgresTestConfiguration.class)
class AiProcessRepositoryTest {

    @Autowired
    private AiProcessRepository aiProcessRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void savesAndFindsAiProcess() {
        User user = userRepository.save(new User("ai-process-repository@example.test", "test-password-hash"));
        Memo memo = new Memo(user, "Javaの学習", "Spring Bootについて学習");
        entityManager.persist(memo);

        AiProcess saved = aiProcessRepository.save(new AiProcess(memo, AiProcessType.INITIAL));
        Long processId = saved.getId();
        Long memoId = memo.getId();
        entityManager.flush();
        entityManager.clear();

        AiProcess reloaded = aiProcessRepository.findById(processId).orElseThrow();

        assertThat(reloaded).isNotSameAs(saved);
        assertThat(reloaded.getId()).isEqualTo(processId);
        assertThat(reloaded.getMemo().getId()).isEqualTo(memoId);
        assertThat(reloaded.getProcessType()).isEqualTo(AiProcessType.INITIAL);
        assertThat(reloaded.getStatus()).isEqualTo(AiProcessStatus.PROCESSING);
    }

    @Test
    void returnsEmptyWhenIdDoesNotExist() {
        // 未使用IDだけを確保し、対応する行はINSERTしない。
        Long missingId = jdbcTemplate.queryForObject("SELECT nextval('ai_processes_id_seq')", Long.class);

        assertThat(aiProcessRepository.findById(missingId)).isEmpty();
    }
}
