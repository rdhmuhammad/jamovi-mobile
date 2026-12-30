"""Server resource limit, duration timeout, crash recovery, and dataset bound tests (JM-502)."""

from __future__ import annotations

import asyncio
from pathlib import Path
from types import SimpleNamespace

import pytest

from jamovi.server import jamovi_pb2 as jcoms
from jamovi.server.datasetcontroller import ForbiddenOp
from jamovi.server.engine import ANALYSIS_ERROR, Engine
from jamovi.server.permissions import Permissions
from jamovi.server.session import Session
from jamovi.server.utils import conf
from jamovi.server.utils.stream import ProgressStream


@pytest.mark.asyncio
async def test_engine_resolves_duration_limit_from_both_conf_keys():
    parent = SimpleNamespace(_next_conn_index=0)
    e1 = Engine(parent, '/tmp', 'ipc:///tmp/test-c1', {'analysis_duration_limit': '45'})
    assert e1._analysis_duration_limit == 45

    e2 = Engine(parent, '/tmp', 'ipc:///tmp/test-c2', {'limit_analyses_duration': '90'})
    assert e2._analysis_duration_limit == 90

    e3 = Engine(parent, '/tmp', 'ipc:///tmp/test-c3', {'analysis_duration_limit': '0', 'limit_analyses_duration': '0'})
    assert e3._analysis_duration_limit is None


@pytest.mark.asyncio
async def test_engine_timeout_returns_graceful_error_and_restarts():
    parent = SimpleNamespace(_next_conn_index=0)
    engine = Engine(parent, '/tmp', 'ipc:///tmp/test-timeout', {'limit_analyses_duration': '0'})
    engine._analysis_duration_limit = 0.05

    lifecycle = {'stopped': 0, 'restarted': 0, 'sent': 0}

    class _FakeSocket:
        def send(self, _payload):
            lifecycle['sent'] += 1

    async def _fake_stop():
        lifecycle['stopped'] += 1

    async def _fake_restart():
        lifecycle['restarted'] += 1

    engine._socket = _FakeSocket()
    engine._stopped.clear()
    engine._running.set()
    engine.stop = _fake_stop
    engine.restart = _fake_restart

    req = jcoms.AnalysisRequest(instanceId='inst-1', analysisId=2, name='cfa', ns='jmv', revision=1)
    stream = ProgressStream()
    await asyncio.wait_for(engine.run(req, stream), timeout=5.0)
    res = await asyncio.wait_for(stream, timeout=5.0)

    assert res is not None
    assert res.status == ANALYSIS_ERROR
    assert 'time limits' in res.results.error.message.lower()
    assert lifecycle['stopped'] == 1
    assert lifecycle['restarted'] == 1


@pytest.mark.asyncio
async def test_engine_crash_returns_resource_limit_error_and_restarts():
    parent = SimpleNamespace(_next_conn_index=0)
    engine = Engine(parent, '/tmp', 'ipc:///tmp/test-crash', {})

    lifecycle = {'restarted': 0}

    class _FakeSocket:
        def send(self, _payload):
            engine._stopped.set()

    async def _fake_restart():
        lifecycle['restarted'] += 1

    engine._socket = _FakeSocket()
    engine._stopped.clear()
    engine._running.set()
    engine.restart = _fake_restart

    req = jcoms.AnalysisRequest(instanceId='inst-1', analysisId=4, name='anovaRM', ns='jmv', revision=1)
    stream = ProgressStream()
    await asyncio.wait_for(engine.run(req, stream), timeout=5.0)
    res = await asyncio.wait_for(stream, timeout=5.0)

    assert res is not None
    assert res.status == ANALYSIS_ERROR
    assert 'resource limit' in res.results.error.message.lower()
    assert lifecycle['restarted'] == 1


@pytest.mark.asyncio
async def test_permissions_enforce_max_rows_and_columns_without_crashing(tmp_path: Path):
    prev_mode = conf.get('mode', 'normal')
    prev_rows = conf.get('permissions_max_rows')
    prev_cols = conf.get('permissions_max_columns')

    class _FakeComs:
        def __init__(self):
            self.sent = []
            self.errors = []

        def add_close_listener(self, _listener):
            pass

        def remove_close_listener(self, _listener):
            pass

        def send(self, msg, instance_id='', request=None):
            self.sent.append((msg, instance_id))

        def send_error(self, operation, msg, instance_id='', request=None):
            self.errors.append((operation, msg, instance_id))

        def broadcast(self, msg, instance_id='', exclude=None):
            self.sent.append((msg, instance_id))

    try:
        conf.set('mode', 'cloud')
        conf.set('permissions_max_rows', '25')
        conf.set('permissions_max_columns', '5')
        Permissions._perms = None

        session = Session(str(tmp_path), 'perm-sess')
        instance = await session.create()
        coms = _FakeComs()
        instance.set_coms(coms)
        try:
            stream = instance.open('')
            async for _ in stream:
                pass
            await stream

            # Exceeding maxRows sends ForbiddenOp error without crashing
            over_rows = jcoms.DataSetRR(op=jcoms.GetSet.Value('SET'))
            blk = over_rows.data.add()
            blk.rowStart = 25
            blk.rowCount = 1
            blk.columnStart = 0
            blk.columnCount = 1
            blk.values.add().d = 1.0
            await instance.on_request(over_rows)
            assert len(coms.errors) == 1
            assert '25 rows' in coms.errors[0][1]

            # Exceeding maxColumns sends ForbiddenOp error without crashing
            over_cols = jcoms.DataSetRR(op=jcoms.GetSet.Value('SET'))
            blk2 = over_cols.data.add()
            blk2.rowStart = 0
            blk2.rowCount = 1
            blk2.columnStart = 5
            blk2.columnCount = 1
            blk2.values.add().d = 2.0
            await instance.on_request(over_cols)
            assert len(coms.errors) == 2
            assert '5 columns' in coms.errors[1][1]

            # Normal in-bounds write succeeds cleanly afterwards
            ok_req = jcoms.DataSetRR(op=jcoms.GetSet.Value('SET'), incData=True)
            blk3 = ok_req.data.add()
            blk3.rowStart = 0
            blk3.rowCount = 1
            blk3.columnStart = 0
            blk3.columnCount = 1
            blk3.values.add().d = 42.5
            await instance.on_request(ok_req)
            assert len(coms.errors) == 2
            assert len(coms.sent) >= 1
        finally:
            session.stop()
    finally:
        conf.set('mode', prev_mode)
        conf.set('permissions_max_rows', prev_rows)
        conf.set('permissions_max_columns', prev_cols)
        Permissions._perms = None
