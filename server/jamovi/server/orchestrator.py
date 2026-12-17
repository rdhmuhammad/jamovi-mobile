"""Isolated Per-User Session Orchestrator & Persistent Workspace Routing (JM-103, JM-104).

Isolates ``Session``, ``Modules``, ``Settings``, ``session_temp/external``,
ephemeral uploads, and persistent ``.omv`` workspace directories per authenticated
``user_id``, preventing cross-user dataset, resource, or temp-file leakage.
"""

from __future__ import annotations

import asyncio
import hashlib
import logging
import os
import re
import uuid
from dataclasses import dataclass
from shutil import rmtree
from typing import Callable

from .auth import AuthError, Principal
from .session import Session, SessionEvent
from .utils import conf

log = logging.getLogger(__name__)

_SLUG_CLEAN_RE = re.compile(r'[^A-Za-z0-9._-]+')


def user_storage_slug(user_id: str) -> str:
    """Deterministic, traversal-safe directory name unique to ``user_id``."""
    cleaned = _SLUG_CLEAN_RE.sub('_', user_id).strip('._-') or 'user'
    digest = hashlib.sha256(user_id.encode('utf-8')).hexdigest()[:10]
    return f'{cleaned[:48]}-{digest}'


@dataclass
class UserWorkspace:
    user_id: str
    slug: str
    session: Session
    spool_dir: str
    upload_dir: str
    storage_dir: str
    projects_dir: str
    settings_path: str


class SessionOrchestrator:
    """Manages isolated per-user ``Session`` objects and instance ownership."""

    def __init__(
        self,
        *,
        spool_root: str,
        storage_root: str | None = None,
        max_sessions: int | None = None,
        update_request_handler: Callable[[str], None] | None = None,
        start_runners: bool = True,
    ):
        self._spool_root = os.path.realpath(spool_root)
        raw_storage = storage_root or conf.get('storage_path')
        if raw_storage:
            self._storage_root = os.path.realpath(raw_storage)
            self._persistent_storage = True
        else:
            self._storage_root = os.path.join(self._spool_root, 'storage')
            self._persistent_storage = False

        os.makedirs(self._spool_root, exist_ok=True)
        os.makedirs(self._storage_root, exist_ok=True)

        if max_sessions is not None:
            self._max_sessions = max_sessions
        else:
            raw_max = conf.get('max_sessions')
            self._max_sessions = int(raw_max) if raw_max else 16

        self._update_request_handler = update_request_handler
        self._start_runners = start_runners
        self._workspaces: dict[str, UserWorkspace] = {}
        self._user_locks: dict[str, asyncio.Lock] = {}
        self._instance_owners: dict[str, str] = {}

    @property
    def storage_root(self) -> str:
        return self._storage_root

    @property
    def has_persistent_storage(self) -> bool:
        return self._persistent_storage

    @property
    def active_user_count(self) -> int:
        return len(self._workspaces)

    def _lock_for(self, user_id: str) -> asyncio.Lock:
        lock = self._user_locks.get(user_id)
        if lock is None:
            lock = asyncio.Lock()
            self._user_locks[user_id] = lock
        return lock

    async def _evict_ended_workspaces(self) -> None:
        ended_users = [
            uid for uid, ws in list(self._workspaces.items())
            if ws.session.is_ended
        ]
        for uid in ended_users:
            await self.close_user_workspace(uid)

    async def get_or_create_workspace(self, user_id: str) -> UserWorkspace:
        async with self._lock_for(user_id):
            await self._evict_ended_workspaces()
            existing = self._workspaces.get(user_id)
            if existing is not None and not existing.session.is_ended:
                return existing

            if len(self._workspaces) >= self._max_sessions:
                # Try evicting an idle workspace with zero active connections
                for candidate_uid, candidate_ws in list(self._workspaces.items()):
                    has_active = any(inst.is_active for inst in candidate_ws.session.values())
                    if not has_active:
                        await self.close_user_workspace(candidate_uid)
                        break
                if len(self._workspaces) >= self._max_sessions:
                    raise AuthError(503, 'Server session capacity reached; try again shortly')

            slug = user_storage_slug(user_id)
            user_spool = os.path.realpath(os.path.join(self._spool_root, 'users', slug))
            upload_dir = os.path.realpath(os.path.join(user_spool, 'uploads'))
            user_storage = os.path.realpath(os.path.join(self._storage_root, 'users', slug))
            projects_dir = os.path.realpath(os.path.join(user_storage, 'projects'))
            settings_path = os.path.realpath(os.path.join(user_storage, 'settings.json'))

            os.makedirs(user_spool, exist_ok=True)
            os.makedirs(upload_dir, exist_ok=True)
            os.makedirs(projects_dir, exist_ok=True)

            session_id = str(uuid.uuid4())
            session = Session(
                user_spool,
                session_id,
                settings_path=settings_path,
                workspace_path=projects_dir,
                upload_path=upload_dir,
            )
            if self._update_request_handler is not None:
                session.set_update_request_handler(self._update_request_handler)

            def _on_session_event(event: SessionEvent, owner: str = user_id) -> None:
                if event.type == SessionEvent.Type.INSTANCE_STARTED:
                    self._instance_owners[event.instance_id] = owner
                elif event.type == SessionEvent.Type.INSTANCE_ENDED:
                    self._instance_owners.pop(event.instance_id, None)

            session.add_session_listener(_on_session_event)
            await session.start(start_runner=self._start_runners)

            workspace = UserWorkspace(
                user_id=user_id,
                slug=slug,
                session=session,
                spool_dir=user_spool,
                upload_dir=upload_dir,
                storage_dir=user_storage,
                projects_dir=projects_dir,
                settings_path=settings_path,
            )
            self._workspaces[user_id] = workspace
            return workspace

    def get_workspace(self, user_id: str) -> UserWorkspace | None:
        ws = self._workspaces.get(user_id)
        if ws is not None and not ws.session.is_ended:
            return ws
        return None

    def register_instance(self, user_id: str, instance_id: str) -> None:
        self._instance_owners[instance_id] = user_id

    def verify_instance_access(self, principal: Principal, instance_id: str) -> None:
        owner = self._instance_owners.get(instance_id)
        if owner is not None and owner != principal.user_id:
            raise AuthError(403, 'Instance belongs to another user')

    def get_authorized_instance(self, principal: Principal, instance_id: str):
        self.verify_instance_access(principal, instance_id)
        ws = self.get_workspace(principal.user_id)
        if ws is None:
            return None, None
        inst = ws.session.get(instance_id)
        return ws, inst

    def ensure_projects_dir(self, user_id: str) -> str:
        slug = user_storage_slug(user_id)
        projects_dir = os.path.realpath(os.path.join(self._storage_root, 'users', slug, 'projects'))
        os.makedirs(projects_dir, exist_ok=True)
        return projects_dir

    def resolve_project_file(self, user_id: str, filename: str) -> str:
        projects_dir = self.ensure_projects_dir(user_id)
        if not filename or '/' in filename or '\\' in filename or filename in ('.', '..'):
            raise PermissionError('Invalid project filename')
        candidate = os.path.realpath(os.path.join(projects_dir, filename))
        if os.path.commonpath([projects_dir, candidate]) != projects_dir:
            raise PermissionError('Path escapes user project workspace')
        return candidate

    def list_user_projects(self, user_id: str) -> list[dict]:
        projects_dir = self.ensure_projects_dir(user_id)
        items: list[dict] = []
        for entry in sorted(os.scandir(projects_dir), key=lambda e: e.name.lower()):
            if entry.is_file() and entry.name.lower().endswith('.omv'):
                st = entry.stat()
                items.append({
                    'filename': entry.name,
                    'path': f'{{{{Workspace}}}}/{entry.name}',
                    'sizeBytes': st.st_size,
                    'modifiedEpoch': st.st_mtime,
                })
        return items

    async def close_user_workspace(self, user_id: str) -> None:
        ws = self._workspaces.pop(user_id, None)
        if ws is None:
            return
        for inst_id in list(ws.session.keys()):
            self._instance_owners.pop(inst_id, None)
        await ws.session.shutdown()
        rmtree(ws.spool_dir, ignore_errors=True)

    async def shutdown(self) -> None:
        for uid in list(self._workspaces.keys()):
            await self.close_user_workspace(uid)
