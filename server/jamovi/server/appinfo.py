
import os.path
from sys import platform

from .utils import conf


def determine_r_version(v):
    if v is None:
        if platform == 'win32':
            v = '3.4.1'
        elif platform == 'darwin':
            v = '3.3.0'
        else:
            v = '3.5.1'
    return v


class AppInfo:

    def __init__(self):
        self._app_name = 'jamovi'
        self._version = None
        self._r_version = None

    def __str__(self):
        return self.app_name + ' ' + self.version

    @property
    def app_name(self):
        return self._app_name

    @property
    def version(self):
        if self._version is None:
            candidates = []
            configured = conf.get('version_path', False)
            if configured:
                candidates.append(configured)
            home = conf.get('home')
            if home:
                candidates.append(os.path.join(home, 'Resources', 'jamovi', 'version'))
                candidates.append(os.path.join(home, 'version'))
            repo_version = os.path.abspath(
                os.path.join(os.path.dirname(__file__), '..', '..', '..', 'version')
            )
            candidates.append(repo_version)
            for candidate in candidates:
                try:
                    if os.path.isfile(candidate):
                        with open(candidate, 'r', encoding='utf-8') as version_file:
                            self._version = version_file.readline().strip()
                            if self._version:
                                break
                except Exception:
                    continue
            if not self._version:
                self._version = '0.0.0.0'
        return self._version

    @property
    def r_version(self):
        if self._r_version is None:
            v = conf.get('r_version')
            v = determine_r_version(v)
            self._r_version = v
        return self._r_version

    @property
    def os(self):
        if platform == 'win32':
            return 'win64'
        elif platform == 'darwin':
            return 'macos'
        else:
            return 'linux'


app_info = AppInfo()
