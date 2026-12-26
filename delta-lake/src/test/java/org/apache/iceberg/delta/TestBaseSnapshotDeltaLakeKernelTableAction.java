/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.iceberg.delta;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.delta.kernel.Operation;
import io.delta.kernel.Table;
import io.delta.kernel.Transaction;
import io.delta.kernel.TransactionBuilder;
import io.delta.kernel.defaults.engine.DefaultEngine;
import io.delta.kernel.engine.Engine;
import io.delta.kernel.types.IntegerType;
import io.delta.kernel.types.StringType;
import io.delta.kernel.types.StructType;
import io.delta.kernel.utils.CloseableIterable;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.apache.hadoop.conf.Configuration;
import org.apache.iceberg.BaseTable;
import org.apache.iceberg.CatalogProperties;
import org.apache.iceberg.FileScanTask;
import org.apache.iceberg.TableProperties;
import org.apache.iceberg.TableScan;
import org.apache.iceberg.catalog.Catalog;
import org.apache.iceberg.catalog.TableIdentifier;
import org.apache.iceberg.exceptions.ValidationException;
import org.apache.iceberg.hadoop.HadoopCatalog;
import org.apache.iceberg.relocated.com.google.common.collect.ImmutableMap;
import org.apache.iceberg.relocated.com.google.common.collect.Lists;
import org.apache.iceberg.relocated.com.google.common.collect.Maps;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class TestBaseSnapshotDeltaLakeKernelTableAction {

  @TempDir private File sourceDeltaFolder;
  @TempDir private File icebergWarehouseFolder;
  private String sourceTableLocation;
  private final Configuration testHadoopConf = new Configuration();
  private String newTableLocation;
  private Catalog testCatalog;

  @BeforeEach
  public void before() throws IOException {
    sourceTableLocation = sourceDeltaFolder.toURI().toString();

    Path icebergTablePath = icebergWarehouseFolder.toPath().resolve("iceberg_table");
    newTableLocation = icebergTablePath.toString();
    Files.createDirectories(icebergTablePath);

    Map<String, String> properties = Maps.newHashMap();
    properties.put(CatalogProperties.WAREHOUSE_LOCATION, icebergWarehouseFolder.toString());

    HadoopCatalog icebergCatalog = new HadoopCatalog();
    icebergCatalog.setConf(new Configuration());
    icebergCatalog.initialize("hadoop_catalog", properties);
    testCatalog = icebergCatalog;
  }

  @Test
  void defaultActionsUsesDeltaKernelAction() {
    assertThat(
            DeltaLakeToIcebergMigrationActionsProvider.defaultActions()
                .snapshotDeltaLakeTable(sourceTableLocation))
        .isInstanceOf(BaseSnapshotDeltaLakeKernelTableAction.class);
  }

  @Test
  public void testRequiredTableIdentifier() {
    SnapshotDeltaLakeTable testAction =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .icebergCatalog(testCatalog)
            .deltaLakeConfiguration(testHadoopConf)
            .tableLocation(newTableLocation);
    assertThatThrownBy(testAction::execute)
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "Iceberg catalog and identifier cannot be null. Make sure to configure the action with a valid Iceberg catalog and identifier.");
  }

  @Test
  public void testRequiredIcebergCatalog() {
    SnapshotDeltaLakeTable testAction =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .as(TableIdentifier.of("test", "test"))
            .deltaLakeConfiguration(testHadoopConf)
            .tableLocation(newTableLocation);
    assertThatThrownBy(testAction::execute)
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "Iceberg catalog and identifier cannot be null. Make sure to configure the action with a valid Iceberg catalog and identifier.");
  }

  @Test
  public void testRequiredDeltaLakeConfiguration() {
    SnapshotDeltaLakeTable testAction =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .as(TableIdentifier.of("test", "test"))
            .icebergCatalog(testCatalog)
            .tableLocation(newTableLocation);
    assertThatThrownBy(testAction::execute)
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("Make sure to configure the action with a valid deltaLakeConfiguration");
  }

  @Test
  public void testDeltaTableColumnMappingFeatureDisabled() throws Exception {
    Engine engine = DefaultEngine.create(testHadoopConf);
    Transaction txn =
        createEmptyDeltaTableTransaction(engine)
            .withTableProperties(engine, Map.of("delta.columnMapping.mode", "name"))
            .build(engine);
    txn.commit(engine, CloseableIterable.emptyIterable());

    SnapshotDeltaLakeTable testAction =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .as(TableIdentifier.of("iceberg_table"))
            .deltaLakeConfiguration(testHadoopConf)
            .icebergCatalog(testCatalog)
            .tableLocation(newTableLocation);

    // Act & check
    assertThatThrownBy(testAction::execute)
        .isInstanceOf(UnsupportedOperationException.class)
        .hasMessage("Conversion of Delta Lake tables with columnMapping feature is not supported.");
  }

  @Test
  public void testDeltaTypeWideningFeatureDisabled() {
    Engine engine = DefaultEngine.create(testHadoopConf);
    createEmptyDeltaTableTransaction(engine)
        .withTableProperties(engine, Map.of("delta.enableTypeWidening", "true"))
        .build(engine)
        .commit(engine, CloseableIterable.emptyIterable());

    TableIdentifier icebergTable = TableIdentifier.of("iceberg_table");
    SnapshotDeltaLakeTable testAction =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .as(icebergTable)
            .deltaLakeConfiguration(testHadoopConf)
            .icebergCatalog(testCatalog)
            .tableLocation(newTableLocation);

    assertThatThrownBy(testAction::execute)
        .isInstanceOf(UnsupportedOperationException.class)
        .hasMessage("Cannot convert Delta Lake table: delta.enableTypeWidening is not supported");
    assertThat(testCatalog.tableExists(icebergTable)).isFalse();
  }

  @Test
  public void testEmptyTableConversion() {
    Engine engine = DefaultEngine.create(testHadoopConf);
    createEmptyDeltaTableTransaction(engine)
        .build(engine)
        .commit(engine, CloseableIterable.emptyIterable());

    TableIdentifier icebergTable = TableIdentifier.of("iceberg_table");
    SnapshotDeltaLakeTable testAction =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .as(icebergTable)
            .deltaLakeConfiguration(testHadoopConf)
            .icebergCatalog(testCatalog)
            .tableLocation(newTableLocation);

    assertThat(testCatalog.tableExists(icebergTable)).isFalse();

    testAction.execute();

    assertThat(testCatalog.tableExists(icebergTable)).isTrue();

    org.apache.iceberg.Table table = testCatalog.loadTable(icebergTable);
    assertThat(((BaseTable) table).operations().current().formatVersion()).isEqualTo(3);
  }

  @Test
  public void testTableCreated() throws Exception {
    DeltaKernelTestUtils.createBasicDeltaTable(testHadoopConf, sourceTableLocation);

    TableIdentifier icebergTable = TableIdentifier.of("iceberg_table");
    SnapshotDeltaLakeTable testAction =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .as(icebergTable)
            .deltaLakeConfiguration(testHadoopConf)
            .icebergCatalog(testCatalog)
            .tableLocation(newTableLocation);

    assertThat(testCatalog.tableExists(icebergTable)).isFalse();

    testAction.execute();

    assertThat(testCatalog.tableExists(icebergTable)).isTrue();
  }

  @Test
  public void testDefaultTableProperties() throws Exception {
    DeltaKernelTestUtils.createBasicDeltaTable(testHadoopConf, sourceTableLocation);

    TableIdentifier icebergTableIdentifier = TableIdentifier.of("iceberg_table");
    SnapshotDeltaLakeTable testAction =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .as(icebergTableIdentifier)
            .deltaLakeConfiguration(testHadoopConf)
            .icebergCatalog(testCatalog)
            .tableLocation(newTableLocation);

    assertThat(testCatalog.tableExists(icebergTableIdentifier)).isFalse();

    testAction.execute();

    assertThat(testCatalog.tableExists(icebergTableIdentifier)).isTrue();

    Map<String, String> properties = testCatalog.loadTable(icebergTableIdentifier).properties();
    assertThat(properties.get("original_location")).isEqualTo(sourceTableLocation);
    assertThat(properties.get("snapshot_source")).isEqualTo("delta");
    assertThat(properties.get("conversion_tool")).isEqualTo("iceberg-delta-lake");
    assertThat(properties.containsKey(TableProperties.DEFAULT_NAME_MAPPING)).isTrue();
  }

  @Test
  public void testCustomTableProperties() throws Exception {
    DeltaKernelTestUtils.createBasicDeltaTable(testHadoopConf, sourceTableLocation);

    TableIdentifier icebergTableIdentifier = TableIdentifier.of("iceberg_table");
    SnapshotDeltaLakeTable testAction =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .as(icebergTableIdentifier)
            .deltaLakeConfiguration(testHadoopConf)
            .icebergCatalog(testCatalog)
            .tableLocation(newTableLocation)
            .tableProperty("custom_prop_1", "custom val 1")
            .tableProperty("custom_prop_2", "custom val 2")
            .tableProperties(
                ImmutableMap.of(
                    "custom_map_prop1", "val 1",
                    "custom_map_prop2", "val 2"));

    assertThat(testCatalog.tableExists(icebergTableIdentifier)).isFalse();

    testAction.execute();

    assertThat(testCatalog.tableExists(icebergTableIdentifier)).isTrue();

    Map<String, String> properties = testCatalog.loadTable(icebergTableIdentifier).properties();
    assertThat(properties.get("custom_prop_1")).isEqualTo("custom val 1");
    assertThat(properties.get("custom_prop_2")).isEqualTo("custom val 2");
    assertThat(properties.get("custom_map_prop1")).isEqualTo("val 1");
    assertThat(properties.get("custom_map_prop2")).isEqualTo("val 2");
  }

  @Test
  public void testCustomTablePropertiesOverlap() throws Exception {
    DeltaKernelTestUtils.createBasicDeltaTable(testHadoopConf, sourceTableLocation);

    TableIdentifier icebergTableIdentifier = TableIdentifier.of("iceberg_table");
    SnapshotDeltaLakeTable testAction =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .as(icebergTableIdentifier)
            .deltaLakeConfiguration(testHadoopConf)
            .icebergCatalog(testCatalog)
            .tableLocation(newTableLocation)
            .tableProperty("custom_prop_1", "custom val 1")
            .tableProperty("custom_prop_1", "custom val 1"); // Overlap

    assertThat(testCatalog.tableExists(icebergTableIdentifier)).isFalse();

    assertThatThrownBy(testAction::execute)
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "Multiple entries with same key: custom_prop_1=custom val 1 and custom_prop_1=custom val 1");
  }

  @Test
  void testDeltaTableNotExist() {
    SnapshotDeltaLakeTable testAction =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .as(TableIdentifier.of("test", "test"))
            .deltaLakeConfiguration(testHadoopConf)
            .icebergCatalog(testCatalog)
            .tableLocation(newTableLocation);

    assertThatThrownBy(testAction::execute)
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage(
            "Delta Lake table does not exist at the given location: %s", sourceTableLocation);
  }

  @Test
  void removeWithoutPartitionValuesOnPartitionedTable() throws Exception {
    Map<String, String> partitionPaths =
        DeltaKernelTestUtils.createPartitionedDeltaTable(testHadoopConf, sourceTableLocation);
    String activePath = partitionPaths.get("active");
    String inactivePath = partitionPaths.get("inactive");

    writeRemoveCommitWithoutPartitionValues(1, activePath, 1_700_000_001_000L);

    TableIdentifier icebergTableId = TableIdentifier.of("iceberg_table");
    SnapshotDeltaLakeTable.Result result =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .as(icebergTableId)
            .deltaLakeConfiguration(testHadoopConf)
            .icebergCatalog(testCatalog)
            .tableLocation(newTableLocation)
            .execute();

    assertThat(result.snapshotDataFilesCount()).isEqualTo(2);

    org.apache.iceberg.Table icebergTable = testCatalog.loadTable(icebergTableId);
    String expectedActiveLocation =
        BaseSnapshotDeltaLakeKernelTableAction.getFullFilePath(activePath, sourceTableLocation);
    String expectedInactiveLocation =
        BaseSnapshotDeltaLakeKernelTableAction.getFullFilePath(inactivePath, sourceTableLocation);

    List<String> v0Locations = plannedFileLocations(icebergTable, "delta-version-0");
    assertThat(v0Locations)
        .containsExactlyInAnyOrder(expectedActiveLocation, expectedInactiveLocation);

    List<String> v1Locations = plannedFileLocations(icebergTable, "delta-version-1");
    assertThat(v1Locations).containsExactly(expectedInactiveLocation);

    List<String> latestLocations = plannedFileLocations(icebergTable, null);
    assertThat(latestLocations).containsExactly(expectedInactiveLocation);
  }

  @Test
  void duplicateRemoveFailsValidation() throws Exception {
    Map<String, String> partitionPaths =
        DeltaKernelTestUtils.createPartitionedDeltaTable(testHadoopConf, sourceTableLocation);
    String activePath = partitionPaths.get("active");

    writeRemoveCommitWithoutPartitionValues(1, activePath, 1_700_000_001_000L);
    writeRemoveCommitWithoutPartitionValues(2, activePath, 1_700_000_002_000L);

    TableIdentifier icebergTableId = TableIdentifier.of("iceberg_table");
    SnapshotDeltaLakeTable testAction =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .as(icebergTableId)
            .deltaLakeConfiguration(testHadoopConf)
            .icebergCatalog(testCatalog)
            .tableLocation(newTableLocation);

    String expectedActiveLocation =
        BaseSnapshotDeltaLakeKernelTableAction.getFullFilePath(activePath, sourceTableLocation);

    assertThatThrownBy(testAction::execute)
        .isInstanceOf(ValidationException.class)
        .hasMessage("Missing required files to delete: [%s]", expectedActiveLocation);
  }

  @Test
  void removeUnknownFileFailsValidation() throws Exception {
    DeltaKernelTestUtils.createPartitionedDeltaTable(testHadoopConf, sourceTableLocation);
    String unknownPath = "status=active/part-unknown.parquet";

    writeRemoveCommitWithoutPartitionValues(1, unknownPath, 1_700_000_001_000L);

    TableIdentifier icebergTableId = TableIdentifier.of("iceberg_table");
    SnapshotDeltaLakeTable testAction =
        new BaseSnapshotDeltaLakeKernelTableAction(sourceTableLocation)
            .as(icebergTableId)
            .deltaLakeConfiguration(testHadoopConf)
            .icebergCatalog(testCatalog)
            .tableLocation(newTableLocation);

    String expectedUnknownLocation =
        BaseSnapshotDeltaLakeKernelTableAction.getFullFilePath(unknownPath, sourceTableLocation);

    assertThatThrownBy(testAction::execute)
        .isInstanceOf(ValidationException.class)
        .hasMessage(
            "Cannot remove file %s at Delta version 1: file was not previously added",
            expectedUnknownLocation);
  }

  private void writeRemoveCommitWithoutPartitionValues(
      long version, String relativePath, long timestamp) throws IOException {
    Path commitFile =
        sourceDeltaFolder
            .toPath()
            .resolve("_delta_log")
            .resolve(String.format("%020d.json", version));
    String commitJson =
        String.format(
            "{\"commitInfo\":{\"timestamp\":%d,\"operation\":\"DELETE\"}}\n"
                + "{\"remove\":{\"path\":\"%s\",\"deletionTimestamp\":%d,\"dataChange\":true}}\n",
            timestamp, relativePath, timestamp);
    Files.writeString(commitFile, commitJson, StandardCharsets.UTF_8);
  }

  private List<String> plannedFileLocations(org.apache.iceberg.Table table, String refName)
      throws IOException {
    TableScan scan = refName != null ? table.newScan().useRef(refName) : table.newScan();
    List<String> locations = Lists.newArrayList();
    try (org.apache.iceberg.io.CloseableIterable<FileScanTask> tasks = scan.planFiles()) {
      for (FileScanTask task : tasks) {
        locations.add(task.file().location());
      }
    }

    return locations;
  }

  private TransactionBuilder createEmptyDeltaTableTransaction(Engine engine) {
    StructType schema =
        new StructType().add("id", IntegerType.INTEGER).add("status", StringType.STRING);
    Table table = Table.forPath(engine, sourceTableLocation);

    return table
        .createTransactionBuilder(engine, "Delta-Iceberg-Converter-Tests", Operation.CREATE_TABLE)
        .withSchema(engine, schema);
  }
}
