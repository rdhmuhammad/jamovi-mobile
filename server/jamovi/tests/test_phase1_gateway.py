"""Phase 1 Server HTTPS Gateway, Auth, Session Isolation & PDF Tests (JM-101..JM-104)."""

from __future__ import annotations

import json
import os
import re
import time
from pathlib import Path
from shutil import rmtree

import aiohttp
import pytest
import pytest_asyncio

from jamovi.server import jamovi_pb2 as jcoms
from jamovi.server.auth import issue_jwt
from jamovi.server.pdfexport import render_html_file_to_pdf, render_html_to_pdf_builtin
from jamovi.server.permissions import Permissions
from jamovi.server.server import Server
from jamovi.server.session import Session, resolve_scheduler_slots
from jamovi.server.utils import conf

REPO_ROOT = Path(__file__).resolve().parents[3]
JWT_SECRET = 'phase1-test-secret-key-at-least-32-bytes-long!'


def _mint(user_id: str, **kwargs) -> str:
    return issue_jwt(
        user_id=user_id,
        secret=JWT_SECRET,
        issuer='jamovi-mobile',
        audience='jamovi-client',
        **kwargs,
    )


def _create_client_stub(base_dir: Path) -> tuple[Path, Path]:
    client_dir = base_dir / 'client'
    assets_dir = client_dir / 'assets'
    i18n_dir = base_dir / 'i18n'
    assets_dir.mkdir(parents=True, exist_ok=True)
    i18n_dir.mkdir(parents=True, exist_ok=True)

    (client_dir / 'index.html').write_text('<!doctype html><html><body>jamovi</body></html>', encoding='utf-8')
    (client_dir / 'analysisui.html').write_text('<!doctype html><html><body>analysisui</body></html>', encoding='utf-8')
    (client_dir / 'resultsview.html').write_text('<!doctype html><html><body>resultsview</body></html>', encoding='utf-8')
    (assets_dir / 'app.js').write_text('console.log("jamovi");', encoding='utf-8')
    (i18n_dir / 'manifest.json').write_text(json.dumps({'available': ['en']}), encoding='utf-8')
    return client_dir, i18n_dir


async def _start_gateway_server(
    tmp_path: Path,
    *,
    storage_dir: Path,
    spool_dir: Path,
    host_a: str = '127.0.0.1',
    host_b: str = '127.0.0.1/analyses',
    host_c: str = '127.0.0.1/results',
    pdf_backend: str = 'builtin',
    max_sessions: str = '4',
) -> tuple[Server, str]:
    client_dir, i18n_dir = _create_client_stub(tmp_path / 'static')
    spool_dir.mkdir(parents=True, exist_ok=True)
    storage_dir.mkdir(parents=True, exist_ok=True)

    conf.set('client_path', str(client_dir))
    conf.set('i18n_path', str(i18n_dir))
    conf.set('spool_path', str(spool_dir))
    conf.set('storage_path', str(storage_dir))
    conf.set('version_path', str(REPO_ROOT / 'version'))
    conf.set('mode', 'cloud')
    conf.set('auth_mode', 'jwt')
    conf.set('jwt_secret', JWT_SECRET)
    conf.set('jwt_issuer', 'jamovi-mobile')
    conf.set('jwt_audience', 'jamovi-client')
    conf.set('public_scheme', 'https')
    conf.set('server_profile', 'single_user')
    conf.set('max_sessions', max_sessions)
    conf.set('pdf_backend', pdf_backend)
    conf.set('engine_runner', 'noop')
    conf.set('listen_port', '0')
    conf.set('hostname', '127.0.0.1')
    conf.set('host_a', host_a)
    conf.set('host_b', host_b)
    conf.set('host_c', host_c)
    Permissions._perms = None

    server = Server(bind_host='127.0.0.1', stdin_slave=False)
    server.start()
    port_a, _port_b, _port_c, _key = await server.ports_opened
    return server, f'http://127.0.0.1:{port_a}'


async def _stop_gateway_server(server: Server) -> None:
    server.stop()
    await server.wait_ended()


@pytest_asyncio.fixture
async def conf_guard():
    conf.init()
    orig_values = dict(conf.config_values)
    orig_perms = Permissions._perms
    yield
    conf.config_values.clear()
    conf.config_values.update(orig_values)
    Permissions._perms = orig_perms


def _parse_ndjson(text: str) -> list[dict]:
    return [json.loads(line) for line in text.splitlines() if line.strip()]


# -- JM-101: Proxy config, origin routing, /version, WSS CSP ----------------


def test_jm101_proxy_and_compose_configs_present():
    caddyfile = (REPO_ROOT / 'deploy' / 'Caddyfile').read_text(encoding='utf-8')
    nginx_conf = (REPO_ROOT / 'deploy' / 'nginx.conf').read_text(encoding='utf-8')
    compose = (REPO_ROOT / 'docker-compose.yaml').read_text(encoding='utf-8')

    assert '{$JAMOVI_PUBLIC_HOST:localhost}' in caddyfile
    assert 'flush_interval -1' in caddyfile
    assert 'X-Forwarded-Proto' in caddyfile
    assert 'location ~ ^/[a-f0-9-]+/coms$' in nginx_conf
    assert 'proxy_set_header Upgrade $http_upgrade;' in nginx_conf
    assert 'caddy:' in compose and 'jamovi_storage:/data/jamovi' in compose


@pytest.mark.asyncio
async def test_jm101_version_config_js_and_wss_csp(conf_guard, tmp_path: Path):
    server, base_url = await _start_gateway_server(
        tmp_path,
        storage_dir=tmp_path / 'storage',
        spool_dir=tmp_path / 'spool',
    )
    try:
        async with aiohttp.ClientSession() as http:
            # Public /version endpoints work without bearer auth (GET & HEAD)
            async with http.get(f'{base_url}/version') as resp:
                assert resp.status == 200
                assert (await resp.text()).strip() == '28.21.0.0'

            async with http.head(f'{base_url}/version') as resp:
                assert resp.status == 200

            async with http.get(f'{base_url}/analyses/version') as resp:
                assert resp.status == 200
                assert (await resp.text()).strip() == '28.21.0.0'

            async with http.get(f'{base_url}/results/version') as resp:
                assert resp.status == 200
                assert (await resp.text()).strip() == '28.21.0.0'

            token = _mint('alice')
            headers = {'Authorization': f'Bearer {token}'}

            async with http.get(f'{base_url}/config.js', headers=headers) as resp:
                assert resp.status == 200
                js_body = await resp.text()
                assert '/analyses' in js_body and '/results' in js_body

            # Ensure /analyses/assets/* reaches analysisui subapp without route collision
            async with http.get(f'{base_url}/analyses/assets/app.js', headers=headers) as resp:
                assert resp.status == 200
                csp = resp.headers.get('Content-Security-Policy', '')
                assert 'wss:' in csp
                assert 'frame-src' in csp
    finally:
        await _stop_gateway_server(server)


# -- JM-102: Authentication & Per-Request Token Gateway ---------------------


@pytest.mark.asyncio
async def test_jm102_unauthenticated_requests_return_401(conf_guard, tmp_path: Path):
    server, base_url = await _start_gateway_server(
        tmp_path,
        storage_dir=tmp_path / 'storage',
        spool_dir=tmp_path / 'spool',
    )
    try:
        async with aiohttp.ClientSession() as http:
            fake_id = '11111111-1111-1111-1111-111111111111'
            checks = [
                ('GET', '/open'),
                ('POST', '/open'),
                ('POST', f'/{fake_id}/save'),
                ('POST', f'/{fake_id}/upload'),
                ('GET', f'/{fake_id}/coms'),
                ('GET', '/api/datasets'),
                ('GET', '/api/projects'),
                ('POST', '/utils/to-pdf'),
            ]
            for method, route in checks:
                async with http.request(method, f'{base_url}{route}') as resp:
                    assert resp.status == 401, f'{method} {route} returned {resp.status}'
                    assert 'Bearer' in resp.headers.get('WWW-Authenticate', '')

            # Expired and wrong-secret tokens must also get 401
            expired = _mint('alice', ttl_seconds=-10)
            async with http.get(f'{base_url}/open', headers={'Authorization': f'Bearer {expired}'}) as resp:
                assert resp.status == 401

            async with http.get(f'{base_url}/open', headers={'Authorization': 'Basic dXNlcjpwYXNz'}) as resp:
                assert resp.status == 401
    finally:
        await _stop_gateway_server(server)


@pytest.mark.asyncio
async def test_jm102_bearer_token_scopes_user_and_instance(conf_guard, tmp_path: Path):
    server, base_url = await _start_gateway_server(
        tmp_path,
        storage_dir=tmp_path / 'storage',
        spool_dir=tmp_path / 'spool',
    )
    try:
        alice_tok = _mint('alice')
        alice_headers = {'Authorization': f'Bearer {alice_tok}'}

        async with aiohttp.ClientSession() as http:
            async with http.get(f'{base_url}/open', headers=alice_headers) as resp:
                assert resp.status == 200
                inst_a = _parse_ndjson(await resp.text())[-1]['instanceId']

            async with http.get(f'{base_url}/open', headers=alice_headers) as resp:
                assert resp.status == 200
                inst_b = _parse_ndjson(await resp.text())[-1]['instanceId']

            pinned_tok = _mint('alice', instance_id=inst_a)
            pinned_headers = {'Authorization': f'Bearer {pinned_tok}'}

            # Allowed on pinned instance via Sec-WebSocket-Protocol bearer subprotocol
            ws_url = base_url.replace('http://', 'ws://') + f'/{inst_a}/coms'
            async with http.ws_connect(ws_url, protocols=('bearer', pinned_tok)) as ws:
                req_msg = jcoms.ComsMessage()
                req_msg.id = 1
                req_msg.instanceId = inst_a
                req_msg.payloadType = 'InfoRequest'
                req_msg.payload = jcoms.InfoRequest().SerializeToString()
                await ws.send_bytes(req_msg.SerializeToString())

                reply_bytes = await ws.receive_bytes()
                reply = jcoms.ComsMessage()
                reply.ParseFromString(reply_bytes)
                assert reply.id == 1
                assert reply.instanceId == inst_a
                assert reply.payloadType == 'InfoResponse'

                # Addressing another instance inside the WS frame is rejected
                cross_msg = jcoms.ComsMessage()
                cross_msg.id = 2
                cross_msg.instanceId = inst_b
                cross_msg.payloadType = 'InfoRequest'
                cross_msg.payload = jcoms.InfoRequest().SerializeToString()
                await ws.send_bytes(cross_msg.SerializeToString())

                err_reply = jcoms.ComsMessage()
                err_reply.ParseFromString(await ws.receive_bytes())
                assert err_reply.status == jcoms.Status.Value('ERROR')

            # Pinned token is forbidden on inst_b across HTTP and WS upgrade
            async with http.post(f'{base_url}/{inst_b}/save', headers=pinned_headers) as resp:
                assert resp.status == 403
            async with http.post(f'{base_url}/{inst_b}/upload', headers=pinned_headers) as resp:
                assert resp.status == 403
            async with http.get(f'{base_url}/{inst_b}/coms', headers=pinned_headers) as resp:
                assert resp.status == 403
    finally:
        await _stop_gateway_server(server)


# -- JM-103: Multi-user isolation & Scheduler(1, 1) tuning ------------------


def test_jm103_scheduler_profiles_and_engine_counts(conf_guard, tmp_path: Path):
    conf.set('engine_runner', 'noop')

    conf.set('server_profile', 'default')
    conf.set('scheduler_init_slots', '')
    conf.set('scheduler_run_slots', '')
    assert resolve_scheduler_slots(conf) == (1, 3)
    s_default = Session(str(tmp_path / 's_def'), 's1')
    assert s_default.scheduler_slots == (1, 3)
    assert s_default.engine_count == 4

    conf.set('server_profile', 'single_user')
    assert resolve_scheduler_slots(conf) == (1, 1)
    s_single = Session(str(tmp_path / 's_one'), 's2')
    assert s_single.scheduler_slots == (1, 1)
    assert s_single.engine_count == 2

    conf.set('server_profile', 'minimal')
    assert resolve_scheduler_slots(conf) == (0, 1)
    s_min = Session(str(tmp_path / 's_min'), 's3')
    assert s_min.scheduler_slots == (0, 1)
    assert s_min.engine_count == 1

    conf.set('scheduler_init_slots', '0')
    conf.set('scheduler_run_slots', '0')
    with pytest.raises(ValueError):
        resolve_scheduler_slots(conf)


@pytest.mark.asyncio
async def test_jm103_two_users_cannot_access_each_others_datasets_res_or_temp(conf_guard, tmp_path: Path):
    server, base_url = await _start_gateway_server(
        tmp_path,
        storage_dir=tmp_path / 'storage',
        spool_dir=tmp_path / 'spool',
    )
    try:
        alice_hdrs = {'Authorization': f'Bearer {_mint("alice")}'}
        bob_hdrs = {'Authorization': f'Bearer {_mint("bob")}'}

        async with aiohttp.ClientSession() as http:
            async with http.get(f'{base_url}/open', headers=alice_hdrs) as resp:
                assert resp.status == 200
                alice_inst_id = _parse_ndjson(await resp.text())[-1]['instanceId']

            async with http.get(f'{base_url}/open', headers=bob_hdrs) as resp:
                assert resp.status == 200
                bob_inst_id = _parse_ndjson(await resp.text())[-1]['instanceId']

            # Put a resource file and an external temp file inside alice's workspace
            ws_alice = server._orchestrator.get_workspace('alice')
            ws_bob = server._orchestrator.get_workspace('bob')
            assert ws_alice is not None and ws_bob is not None
            assert ws_alice.spool_dir != ws_bob.spool_dir
            assert ws_alice.projects_dir != ws_bob.projects_dir
            assert ws_alice.settings_path != ws_bob.settings_path

            alice_inst = ws_alice.session[alice_inst_id]
            res_file = Path(alice_inst.instance_path) / '01 test' / 'resources' / 'plot.png'
            res_file.parent.mkdir(parents=True, exist_ok=True)
            res_file.write_bytes(b'ALICE_PNG')

            ext_file = Path(ws_alice.session.session_temp) / 'external' / 'secret.csv'
            ext_file.parent.mkdir(parents=True, exist_ok=True)
            ext_file.write_bytes(b'a,b\n1,2\n')

            # Alice sees only her dataset & can read her /res/ and /temp/
            async with http.get(f'{base_url}/api/datasets', headers=alice_hdrs) as resp:
                assert resp.status == 200
                alice_ds = await resp.json()
                assert [d['id'] for d in alice_ds] == [alice_inst_id]

            async with http.get(f'{base_url}/results/{alice_inst_id}/1/res/01%20test/resources/plot.png', headers=alice_hdrs) as resp:
                assert resp.status == 200
                assert await resp.read() == b'ALICE_PNG'

            # Bob sees only his dataset and is denied access to Alice's /res/ and /temp/
            async with http.get(f'{base_url}/api/datasets', headers=bob_hdrs) as resp:
                assert resp.status == 200
                bob_ds = await resp.json()
                assert [d['id'] for d in bob_ds] == [bob_inst_id]

            async with http.get(f'{base_url}/results/{alice_inst_id}/1/res/01%20test/resources/plot.png', headers=bob_hdrs) as resp:
                assert resp.status == 403

            async with http.get(f'{base_url}/{alice_inst_id}/temp/secret.csv', headers=bob_hdrs) as resp:
                assert resp.status == 403
            assert ext_file.exists()  # Bob's denied request did not consume Alice's one-shot temp file

            async with http.get(f'{base_url}/{alice_inst_id}/temp/secret.csv', headers=alice_hdrs) as resp:
                assert resp.status == 200
                assert await resp.text() == 'a,b\n1,2\n'
            assert not ext_file.exists()

            # Closing Alice's session leaves Bob's session running
            async with http.post(f'{base_url}/end', headers=alice_hdrs) as resp:
                assert resp.status == 200
            assert server._orchestrator.get_workspace('alice') is None
            assert server._orchestrator.get_workspace('bob') is not None
    finally:
        await _stop_gateway_server(server)


@pytest.mark.asyncio
async def test_jm102_jm103_upload_isolation_and_capacity_limit(conf_guard, tmp_path: Path):
    server, base_url = await _start_gateway_server(
        tmp_path,
        storage_dir=tmp_path / 'storage',
        spool_dir=tmp_path / 'spool',
        max_sessions='1',
    )
    try:
        alice_hdrs = {'Authorization': f'Bearer {_mint("alice")}'}
        bob_hdrs = {'Authorization': f'Bearer {_mint("bob")}'}
        async with aiohttp.ClientSession() as http:
            async with http.get(f'{base_url}/open', headers=alice_hdrs) as resp:
                assert resp.status == 200
                alice_inst_id = _parse_ndjson(await resp.text())[-1]['instanceId']

            # Alice uploads a file into her isolated session_temp
            up_form = aiohttp.FormData()
            up_form.add_field('file', b'col1,col2\n1,2\n', filename='sample.csv', content_type='text/csv')
            async with http.post(f'{base_url}/{alice_inst_id}/upload', headers=alice_hdrs, data=up_form) as resp:
                assert resp.status == 200
                uploaded = await resp.json()
                assert len(uploaded) == 1
                assert uploaded[0]['filename'] == 'sample.csv'

            # Bob cannot upload to Alice's instance
            bob_form = aiohttp.FormData()
            bob_form.add_field('file', b'x\n1\n', filename='evil.csv', content_type='text/csv')
            async with http.post(f'{base_url}/{alice_inst_id}/upload', headers=bob_hdrs, data=bob_form) as resp:
                assert resp.status == 403

            # While Alice holds an active WebSocket connection, max_sessions=1 rejects Bob with 503
            ws_url = base_url.replace('http://', 'ws://') + f'/{alice_inst_id}/coms'
            async with http.ws_connect(ws_url, headers=alice_hdrs):
                async with http.get(f'{base_url}/open', headers=bob_hdrs) as resp:
                    assert resp.status == 503

            # Once Alice disconnects (idle workspace), capacity eviction allows Bob
            async with http.get(f'{base_url}/open', headers=bob_hdrs) as resp:
                assert resp.status == 200
    finally:
        await _stop_gateway_server(server)


@pytest.mark.asyncio
async def test_jm101_jm102_host_separated_origins_enforce_auth(conf_guard, tmp_path: Path):
    server, base_url = await _start_gateway_server(
        tmp_path,
        storage_dir=tmp_path / 'storage',
        spool_dir=tmp_path / 'spool',
        host_a='jamovi.test',
        host_b='a.jamovi.test',
        host_c='r.jamovi.test',
    )
    try:
        alice_hdrs = {'Authorization': f'Bearer {_mint("alice")}'}
        bob_hdrs = {'Authorization': f'Bearer {_mint("bob")}'}
        async with aiohttp.ClientSession() as http:
            async with http.get(f'{base_url}/version', headers={'Host': 'jamovi.test'}) as resp:
                assert resp.status == 200
                assert (await resp.text()).strip() == '28.21.0.0'

            async with http.get(f'{base_url}/open', headers={**alice_hdrs, 'Host': 'jamovi.test'}) as resp:
                assert resp.status == 200
                alice_inst_id = _parse_ndjson(await resp.text())[-1]['instanceId']

            ws_alice = server._orchestrator.get_workspace('alice')
            assert ws_alice is not None
            res_file = Path(ws_alice.session[alice_inst_id].instance_path) / '01 test' / 'resources' / 'fig.png'
            res_file.parent.mkdir(parents=True, exist_ok=True)
            res_file.write_bytes(b'HOST_PNG')

            async with http.get(
                f'{base_url}/{alice_inst_id}/1/res/01%20test/resources/fig.png',
                headers={**bob_hdrs, 'Host': 'r.jamovi.test'},
            ) as resp:
                assert resp.status == 403

            async with http.get(
                f'{base_url}/{alice_inst_id}/1/res/01%20test/resources/fig.png',
                headers={**alice_hdrs, 'Host': 'r.jamovi.test'},
            ) as resp:
                assert resp.status == 200
                assert await resp.read() == b'HOST_PNG'
    finally:
        await _stop_gateway_server(server)


# -- JM-104: Persistent .omv Storage & Headless PDF Strategy ----------------


@pytest.mark.asyncio
async def test_jm104_persistent_omv_survives_server_restart(conf_guard, tmp_path: Path):
    persistent_storage = tmp_path / 'persistent-storage'
    spool_1 = tmp_path / 'spool-1'
    spool_2 = tmp_path / 'spool-2'
    alice_hdrs = {'Authorization': f'Bearer {_mint("alice")}'}
    bob_hdrs = {'Authorization': f'Bearer {_mint("bob")}'}

    server_1, base_url_1 = await _start_gateway_server(
        tmp_path / 'srv1',
        storage_dir=persistent_storage,
        spool_dir=spool_1,
    )
    try:
        async with aiohttp.ClientSession() as http:
            async with http.get(f'{base_url_1}/open', headers=alice_hdrs) as resp:
                assert resp.status == 200
                inst_id = _parse_ndjson(await resp.text())[-1]['instanceId']

            ws_url = base_url_1.replace('http://', 'ws://') + f'/{inst_id}/coms'
            async with http.ws_connect(ws_url, headers=alice_hdrs) as ws:
                set_req = jcoms.DataSetRR()
                set_req.op = jcoms.GetSet.Value('SET')
                set_req.incData = True
                block = set_req.data.add()
                block.rowStart = 0
                block.columnStart = 0
                block.rowCount = 2
                block.columnCount = 1
                block.values.add().i = 42
                block.values.add().i = 99

                msg = jcoms.ComsMessage()
                msg.id = 10
                msg.instanceId = inst_id
                msg.payloadType = 'DataSetRR'
                msg.payload = set_req.SerializeToString()
                await ws.send_bytes(msg.SerializeToString())

                ack = jcoms.ComsMessage()
                ack.ParseFromString(await ws.receive_bytes())
                assert ack.status == jcoms.Status.Value('COMPLETE')

            form = aiohttp.FormData()
            form.add_field('options', json.dumps({'path': '{{Workspace}}/study.omv', 'overwrite': True}))
            async with http.post(f'{base_url_1}/{inst_id}/save', headers=alice_hdrs, data=form) as resp:
                assert resp.status == 200
                save_lines = _parse_ndjson(await resp.text())
                assert save_lines[-1]['status'] == 'OK'
                assert save_lines[-1]['path'] == '{{Workspace}}/study.omv'

            # Path traversal outside user workspace must fail
            bad_form = aiohttp.FormData()
            bad_form.add_field('options', json.dumps({'path': '{{Workspace}}/../escape.omv', 'overwrite': True}))
            async with http.post(f'{base_url_1}/{inst_id}/save', headers=alice_hdrs, data=bad_form) as resp:
                assert resp.status == 200
                assert _parse_ndjson(await resp.text())[-1]['status'] == 'error'
    finally:
        await _stop_gateway_server(server_1)

    # Wipe ephemeral spool directory to simulate container recreation
    rmtree(spool_1, ignore_errors=True)

    server_2, base_url_2 = await _start_gateway_server(
        tmp_path / 'srv2',
        storage_dir=persistent_storage,
        spool_dir=spool_2,
    )
    try:
        async with aiohttp.ClientSession() as http:
            async with http.get(f'{base_url_2}/api/projects', headers=alice_hdrs) as resp:
                assert resp.status == 200
                proj_data = await resp.json()
                assert [p['filename'] for p in proj_data['projects']] == ['study.omv']

            async with http.get(f'{base_url_2}/api/projects', headers=bob_hdrs) as resp:
                assert resp.status == 200
                assert (await resp.json())['projects'] == []

            async with http.get(f'{base_url_2}/open?url=%7B%7BWorkspace%7D%7D/study.omv', headers=alice_hdrs) as resp:
                assert resp.status == 200
                open_lines = _parse_ndjson(await resp.text())
                assert open_lines[-1]['status'] == 'OK'
                reopened_id = open_lines[-1]['instanceId']

            ws_url = base_url_2.replace('http://', 'ws://') + f'/{reopened_id}/coms'
            async with http.ws_connect(ws_url, headers=alice_hdrs) as ws:
                get_req = jcoms.DataSetRR()
                get_req.op = jcoms.GetSet.Value('GET')
                get_req.incData = True
                blk = get_req.data.add()
                blk.rowStart = 0
                blk.rowCount = 2
                blk.columnStart = 0
                blk.columnCount = 1

                msg = jcoms.ComsMessage()
                msg.id = 20
                msg.instanceId = reopened_id
                msg.payloadType = 'DataSetRR'
                msg.payload = get_req.SerializeToString()
                await ws.send_bytes(msg.SerializeToString())

                reply = jcoms.ComsMessage()
                reply.ParseFromString(await ws.receive_bytes())
                ds_resp = jcoms.DataSetRR()
                ds_resp.ParseFromString(reply.payload)
                assert [cell.i for cell in ds_resp.data[0].values] == [42, 99]
    finally:
        await _stop_gateway_server(server_2)


@pytest.mark.asyncio
async def test_jm104_headless_pdf_export_succeeds_without_electron(conf_guard, tmp_path: Path):
    html_sample = (
        '<html><body>'
        '<h1>Independent Samples T-Test &mdash; Report</h1>'
        '<p>p &ndash; value &bull; Group A vs Group B</p>'
        '<table><tr><th>Statistic</th><th>df</th><th>p</th></tr>'
        '<tr><td>2.45</td><td>18</td><td>0.025</td></tr></table>'
        '<pre>jmv::ttestIS(formula = score ~ group, data = data)</pre>'
        '</body></html>'
    ).encode('utf-8')

    # Direct pure-Python WinAnsi PDF check (verifies em-dash/en-dash/bullet don't raise UnicodeEncodeError)
    pdf_direct = render_html_to_pdf_builtin(html_sample)
    assert pdf_direct.startswith(b'%PDF-1.4\n')
    assert pdf_direct.endswith(b'%%EOF\n')

    server, base_url = await _start_gateway_server(
        tmp_path,
        storage_dir=tmp_path / 'storage',
        spool_dir=tmp_path / 'spool',
        pdf_backend='builtin',
    )
    try:
        hdrs = {'Authorization': f'Bearer {_mint("alice")}'}
        async with aiohttp.ClientSession() as http:
            async with http.post(f'{base_url}/utils/to-pdf', headers=hdrs, data=html_sample) as resp:
                assert resp.status == 200
                assert resp.headers['Content-Type'] == 'application/pdf'
                pdf_bytes = await resp.read()
                assert pdf_bytes.startswith(b'%PDF-1.4\n')
                assert b'%%EOF' in pdf_bytes

            conf.set('pdf_backend', 'client_delegated')
            async with http.post(f'{base_url}/utils/to-pdf', headers=hdrs, data=html_sample) as resp:
                assert resp.status == 501
                body = await resp.json()
                assert body['code'] == 'client_pdf_delegated'
    finally:
        await _stop_gateway_server(server)
