package io.github.sullis.dbos.playground;

import static org.assertj.core.api.Assertions.assertThat;

import dev.dbos.transact.DBOS;
import dev.dbos.transact.StartWorkflowOptions;
import dev.dbos.transact.config.DBOSConfig;
import dev.dbos.transact.workflow.WorkflowHandle;
import dev.dbos.transact.workflow.WorkflowState;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class SimpleWorkflowTest {

  @Container
  static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18");

  @Test
  void workflowRunsAgainstPostgresContainer() {
    DBOSConfig config =
        DBOSConfig.defaults("dbos-java-playground-test")
            .withDatabaseUrl(postgres.getJdbcUrl())
            .withDbUser(postgres.getUsername())
            .withDbPassword(postgres.getPassword());

    try (DBOS dbos = new DBOS(config)) {
      SimpleWorkflow workflow = dbos.registerProxy(SimpleWorkflow.class, new SimpleWorkflowImpl(dbos));
      dbos.launch();
      assertThat(workflow.run("Testcontainers")).isEqualTo("Hello, Testcontainers from DBOS!");
      dbos.shutdown();
    }
  }

  private static DBOSConfig testConfig() {
    return DBOSConfig.defaults("dbos-java-playground-test")
        .withDatabaseUrl(postgres.getJdbcUrl())
        .withDbUser(postgres.getUsername())
        .withDbPassword(postgres.getPassword());
  }

  @Test
  void multipleConcurrentWorkflowsEachReturnTheirOwnResult() {
    int count = 10;
    try (DBOS dbos = new DBOS(testConfig())) {
      SimpleWorkflow workflow = dbos.registerProxy(SimpleWorkflow.class, new SimpleWorkflowImpl(dbos));
      dbos.launch();

      String prefix = UUID.randomUUID().toString();
      List<WorkflowHandle<String, RuntimeException>> handles = new ArrayList<>();
      IntStream.range(0, count).forEach(i -> {
        String name = "user-" + i;
        handles.add(dbos.startWorkflow(
            () -> workflow.run(name), new StartWorkflowOptions(prefix + "-" + i)));
      });

      for (int i = 0; i < count; i++) {
        WorkflowHandle<String, RuntimeException> handle = handles.get(i);
        assertThat(handle.workflowId()).isEqualTo(prefix + "-" + i);
        assertThat(handle.getResult()).isEqualTo("Hello, user-" + i + " from DBOS!");
        assertThat(dbos.getWorkflowStatus(handle.workflowId()))
            .get()
            .extracting(status -> status.status())
            .isEqualTo(WorkflowState.SUCCESS);
      }
      dbos.shutdown();
    }
  }

  @Test
  void sameWorkflowIdIsIdempotent() {
    try (DBOS dbos = new DBOS(testConfig())) {
      SimpleWorkflow workflow = dbos.registerProxy(SimpleWorkflow.class, new SimpleWorkflowImpl(dbos));
      dbos.launch();

      String workflowId = UUID.randomUUID().toString();
      StartWorkflowOptions options = new StartWorkflowOptions(workflowId);

      String first = dbos.startWorkflow(() -> workflow.run("first"), options).getResult();
      // Same ID, different input: DBOS must return the original, already-recorded result.
      String second = dbos.startWorkflow(() -> workflow.run("second"), options).getResult();

      assertThat(first).isEqualTo("Hello, first from DBOS!");
      assertThat(second).isEqualTo(first);
      assertThat(dbos.listWorkflowSteps(workflowId)).hasSize(1);
      assertThat(dbos.getWorkflowStatus(workflowId))
          .get()
          .extracting(status -> status.status())
          .isEqualTo(WorkflowState.SUCCESS);
      dbos.shutdown();
    }
  }
}
