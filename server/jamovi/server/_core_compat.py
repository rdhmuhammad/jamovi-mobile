"""Pure-Python fallback for ``jamovi.core`` when the C++/Boost Cython extension
is not compiled on a developer/CI host (e.g. running gateway pytest on Windows).

Inside the Linux Docker image (where ``core.cpython-*.so`` is built),
``ensure_core_loaded()`` is a strict no-op and uses the native C++ extension.
"""

from __future__ import annotations

import math
import os
import platform
import re
import sys
import tempfile
from enum import Enum
from typing import Any, Iterable

MISSING_INT = -2147483648
_EURO_DECIMAL_RE = re.compile(r'^\d+(?:,\d+)?$')


class DataType(Enum):
    NONE = 0
    INTEGER = 1
    DECIMAL = 2
    TEXT = 3

    @staticmethod
    def stringify(data_type: DataType) -> str:
        if data_type == DataType.INTEGER:
            return 'Integer'
        if data_type == DataType.DECIMAL:
            return 'Decimal'
        if data_type == DataType.TEXT:
            return 'Text'
        return 'Integer'

    @staticmethod
    def parse(data_type: str) -> DataType:
        if data_type == 'Integer':
            return DataType.INTEGER
        if data_type == 'Decimal':
            return DataType.DECIMAL
        if data_type == 'Text':
            return DataType.TEXT
        return DataType.INTEGER


class MeasureType(Enum):
    NONE = 0
    NOMINAL = 2
    ORDINAL = 3
    CONTINUOUS = 4
    ID = 5

    @staticmethod
    def stringify(measure_type: MeasureType) -> str:
        if measure_type == MeasureType.CONTINUOUS:
            return 'Continuous'
        if measure_type == MeasureType.ORDINAL:
            return 'Ordinal'
        if measure_type == MeasureType.NOMINAL:
            return 'Nominal'
        if measure_type == MeasureType.ID:
            return 'ID'
        return 'None'

    @staticmethod
    def parse(measure_type: str) -> MeasureType:
        if measure_type == 'Continuous':
            return MeasureType.CONTINUOUS
        if measure_type == 'Ordinal':
            return MeasureType.ORDINAL
        if measure_type == 'Nominal':
            return MeasureType.NOMINAL
        if measure_type == 'ID':
            return MeasureType.ID
        if measure_type == 'None':
            return MeasureType.NONE
        return MeasureType.CONTINUOUS


class ColumnType(Enum):
    NONE = 0
    DATA = 1
    COMPUTED = 2
    RECODED = 3
    FILTER = 4
    OUTPUT = 5

    @staticmethod
    def stringify(value: ColumnType) -> str:
        if value == ColumnType.DATA:
            return 'Data'
        if value == ColumnType.COMPUTED:
            return 'Computed'
        if value == ColumnType.RECODED:
            return 'Recoded'
        if value == ColumnType.FILTER:
            return 'Filter'
        if value == ColumnType.OUTPUT:
            return 'Output'
        if value == ColumnType.NONE:
            return 'None'
        return 'Data'

    @staticmethod
    def parse(value: str) -> ColumnType:
        if value == 'Data':
            return ColumnType.DATA
        if value == 'Computed':
            return ColumnType.COMPUTED
        if value == 'Recoded':
            return ColumnType.RECODED
        if value == 'Filter':
            return ColumnType.FILTER
        if value == 'Output':
            return ColumnType.OUTPUT
        if value == 'None':
            return ColumnType.NONE
        return ColumnType.DATA


class Dirs:
    @staticmethod
    def app_data_dir() -> str:
        if sys.platform == 'darwin':
            base = os.path.expanduser('~/Library/Application Support/jamovi')
        elif os.name == 'nt':
            base = os.path.join(
                os.environ.get('APPDATA', os.path.expanduser('~')),
                'jamovi',
            )
        else:
            base = os.path.join(
                os.environ.get('XDG_DATA_HOME', os.path.expanduser('~/.local/share')),
                'jamovi',
            )
        os.makedirs(base, exist_ok=True)
        return base

    @staticmethod
    def temp_dir() -> str:
        return tempfile.gettempdir()

    @staticmethod
    def exe_dir() -> str:
        return os.path.dirname(os.path.abspath(sys.executable))

    @staticmethod
    def home_dir() -> str:
        return os.path.expanduser('~')

    @staticmethod
    def documents_dir() -> str:
        return os.path.join(Dirs.home_dir(), 'Documents')

    @staticmethod
    def downloads_dir() -> str:
        return os.path.join(Dirs.home_dir(), 'Downloads')

    @staticmethod
    def desktop_dir() -> str:
        return os.path.join(Dirs.home_dir(), 'Desktop')


class PlatformInfo:
    @staticmethod
    def platform() -> list[str]:
        return [platform.system().lower(), platform.machine().lower()]


class MemoryMap:
    _registry: dict[str, Any] = {}

    def __init__(self, path: str):
        self.path = path
        self.dataset: DataSet | None = None

    @staticmethod
    def create(path: str, size: int = 4 * 1024 * 1024) -> MemoryMap:
        _ = size
        os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
        mm = MemoryMap(path)
        MemoryMap._registry[path] = mm
        return mm

    def close(self) -> None:
        MemoryMap._registry.pop(self.path, None)


class Column:
    def __init__(self, dataset: DataSet, col_id: int, name: str, import_name: str = ''):
        self._dataset = dataset
        self._id = col_id
        self._name = name
        self._import_name = import_name
        self._description = ''
        self._column_type = ColumnType.DATA
        self._data_type = DataType.INTEGER
        self._measure_type = MeasureType.NOMINAL
        self._auto_measure = True
        self._formula = ''
        self._formula_message = ''
        self._dps = 0
        self._trim_levels = True
        self._active = True
        self._changes = 0
        self._values: list[Any] = [self._missing_sentinel() for _ in range(dataset.row_count)]
        # levels stored as list of [raw_int, label, import_value, pinned, filtered, treat_as_missing]
        self._levels: list[list[Any]] = []
        self._missing_values: list[str] = []

    def _missing_sentinel(self) -> Any:
        if self._data_type == DataType.DECIMAL:
            return float('nan')
        if self._data_type == DataType.TEXT and self._measure_type == MeasureType.ID:
            return ''
        return MISSING_INT

    def _resize(self, count: int) -> None:
        cur = len(self._values)
        if count > cur:
            self._values.extend(self._missing_sentinel() for _ in range(count - cur))
        elif count < cur:
            del self._values[count:]

    @property
    def id(self) -> int:
        return self._id

    @id.setter
    def id(self, value: int) -> None:
        self._id = int(value)

    @property
    def name(self) -> str:
        return self._name

    @name.setter
    def name(self, value: str) -> None:
        if not isinstance(value, str):
            raise TypeError('name must be instance of str')
        self._name = value

    @property
    def import_name(self) -> str:
        return self._import_name

    @import_name.setter
    def import_name(self, value: str) -> None:
        if not isinstance(value, str):
            raise TypeError('name must be instance of str')
        self._import_name = value

    @property
    def description(self) -> str:
        return self._description

    @description.setter
    def description(self, value: str) -> None:
        if not isinstance(value, str):
            raise TypeError('desc must be instance of str')
        self._description = value

    @property
    def column_type(self) -> ColumnType:
        return self._column_type

    @column_type.setter
    def column_type(self, value: ColumnType) -> None:
        if not isinstance(value, ColumnType):
            raise TypeError('column_type must be an instance of ColumnType')
        self._column_type = value

    @property
    def data_type(self) -> DataType:
        return self._data_type

    @property
    def measure_type(self) -> MeasureType:
        return self._measure_type

    @measure_type.setter
    def measure_type(self, value: MeasureType) -> None:
        self._measure_type = value

    @property
    def auto_measure(self) -> bool:
        return self._auto_measure

    @auto_measure.setter
    def auto_measure(self, value: bool) -> None:
        self._auto_measure = bool(value)

    @property
    def formula(self) -> str:
        return self._formula

    @formula.setter
    def formula(self, value: str) -> None:
        self._formula = value

    @property
    def formula_message(self) -> str:
        return self._formula_message

    @formula_message.setter
    def formula_message(self, value: str) -> None:
        self._formula_message = value

    @property
    def dps(self) -> int:
        return self._dps if self._data_type == DataType.DECIMAL else 0

    @dps.setter
    def dps(self, value: int) -> None:
        self._dps = int(value)

    @property
    def trim_levels(self) -> bool:
        return self._trim_levels

    @trim_levels.setter
    def trim_levels(self, value: bool) -> None:
        self._trim_levels = bool(value)

    @property
    def active(self) -> bool:
        return self._active

    @active.setter
    def active(self, value: bool) -> None:
        self._active = bool(value)

    @staticmethod
    def how_many_dps(value: float, max_dp: int = 3) -> int:
        if not math.isfinite(value) or math.isclose(value, 0):
            return 0
        frac = abs(value) % 1
        as_string = f'{frac:.{max_dp}f}'[2:]
        for dp in range(max_dp, 0, -1):
            if as_string[dp - 1] != '0':
                return dp
        return 0

    def determine_dps(self) -> None:
        if self._data_type == DataType.DECIMAL:
            max_dps = 0
            for v in self._values:
                if isinstance(v, (int, float)):
                    max_dps = max(max_dps, Column.how_many_dps(float(v), 3))
                    if max_dps == 3:
                        break
            self._dps = max_dps

    def append(self, value: Any) -> None:
        if self._data_type == DataType.DECIMAL:
            self._values.append(float(value))
        elif self._data_type == DataType.TEXT and self._measure_type == MeasureType.ID:
            self._values.append('' if value is None else str(value))
        else:
            self._values.append(MISSING_INT if value is None else int(value))
        if len(self._values) > self._dataset._row_count:
            self._dataset._row_count = len(self._values)

    def append_level(self, raw: int, label: str, import_value: str | None = None, pinned: bool = False) -> None:
        if import_value is None:
            import_value = label
        self._levels.append([int(raw), str(label), str(import_value), bool(pinned), False, False])

    def insert_level(self, raw: int, label: str, import_value: str | None = None, pinned: bool = False) -> None:
        self.append_level(raw, label, import_value, pinned)
        self._levels.sort(key=lambda entry: entry[0])

    def get_label(self, value: int) -> str:
        if value == MISSING_INT:
            return ''
        for lv in self._levels:
            if lv[0] == value:
                return lv[1]
        return str(value)

    def get_value_for_label(self, label: str) -> int:
        for lv in self._levels:
            if lv[1] == label:
                return lv[0]
        raise KeyError(label)

    def clear_levels(self) -> None:
        self._levels.clear()

    def trim_unused_levels(self) -> None:
        used = set(self._values)
        self._levels = [lv for lv in self._levels if lv[3] or lv[0] in used]

    @property
    def has_levels(self) -> bool:
        return len(self._levels) > 0

    @property
    def level_count(self) -> int:
        return len(self._levels)

    def has_level(self, index_or_name: int | str) -> bool:
        if isinstance(index_or_name, int):
            return any(lv[0] == index_or_name for lv in self._levels)
        return any(lv[1] == index_or_name for lv in self._levels)

    @property
    def levels(self) -> list[tuple[int, str, str, bool, bool, bool]]:
        return [tuple(lv) for lv in self._levels]  # type: ignore[misc]

    @property
    def missing_values(self) -> list[str]:
        return list(self._missing_values)

    @property
    def row_count(self) -> int:
        return len(self._values)

    @property
    def row_count_ex_filtered(self) -> int:
        return self._dataset.row_count_ex_filtered

    @property
    def changes(self) -> int:
        return self._changes

    def clear_at(self, index: int) -> None:
        self._values[index] = self._missing_sentinel()
        self._changes += 1

    def clear(self) -> None:
        for i in range(len(self._values)):
            self.clear_at(i)
        self.clear_levels()

    def set_value(self, index: int, value: Any, initing: bool = False) -> None:
        _ = initing
        if index >= len(self._values):
            raise IndexError(index)
        if self._data_type == DataType.DECIMAL:
            self._values[index] = float('nan') if value is None else float(value)
        elif self._data_type == DataType.TEXT and isinstance(value, str):
            if self._measure_type == MeasureType.ID:
                self._values[index] = value
            elif value == '':
                self._values[index] = MISSING_INT
            else:
                if self.has_level(value):
                    lv_i = self.get_value_for_label(value)
                else:
                    lv_i = len(self._levels)
                    self.append_level(lv_i, value, value, False)
                self._values[index] = lv_i
        else:
            self._values[index] = MISSING_INT if value is None else int(value)
        self._changes += 1

    def set_values(self, index: int, values: Iterable[Any], initing: bool = False) -> None:
        for offset, val in enumerate(values):
            self.set_value(index + offset, val, initing=initing)

    def get_value(self, index: int) -> Any:
        if index >= len(self._values):
            raise IndexError(index)
        raw_val = self._values[index]
        if self._data_type == DataType.DECIMAL:
            return float(raw_val)
        if self._data_type == DataType.TEXT:
            if self._measure_type == MeasureType.ID:
                return str(raw_val)
            return self.get_label(int(raw_val))
        return int(raw_val)

    def get_values(self, index: int, n_rows: int) -> list[Any]:
        return [self.get_value(index + i) for i in range(n_rows)]

    def __getitem__(self, index: int) -> Any:
        return self.get_value(index)

    def __iter__(self):
        for i in range(len(self._values)):
            yield self.get_value(i)

    def raw(self, index: int) -> Any:
        return self._values[index]

    def set_data_type(self, data_type: DataType) -> None:
        if data_type != self._data_type:
            self._data_type = data_type
            self._values = [self._missing_sentinel() for _ in range(len(self._values))]

    def set_measure_type(self, measure_type: MeasureType) -> None:
        self._measure_type = measure_type

    def set_levels(self, levels: Iterable[Any]) -> None:
        self._levels = [
            [int(lv[0]), str(lv[1]), str(lv[2]), bool(lv[3]), False, False]
            for lv in levels
        ]

    def set_missing_values(self, missing_values: Iterable[str]) -> None:
        self._missing_values = [str(mv) for mv in missing_values]

    def change(self, data_type: DataType | None = None, measure_type: MeasureType | None = None, levels: Any = None) -> None:
        target_data = self._data_type if (data_type is None or data_type == DataType.NONE) else data_type
        target_measure = self._measure_type if (measure_type is None or measure_type == MeasureType.NONE) else measure_type

        if target_data != self._data_type or (
            self._data_type == DataType.TEXT and (target_measure == MeasureType.ID) != (self._measure_type == MeasureType.ID)
        ):
            old_data_type = self._data_type
            old_display_vals = [self.get_value(i) for i in range(len(self._values))]
            old_raw_vals = list(self._values)
            self._data_type = target_data
            self._measure_type = target_measure
            self._levels = []

            if target_data == DataType.DECIMAL:
                if old_data_type == DataType.TEXT:
                    non_empty = [s for s in old_display_vals if isinstance(s, str) and s != '']
                    accept_euro = all(_EURO_DECIMAL_RE.match(s) is not None for s in non_empty)
                    new_vals: list[Any] = []
                    for s in old_display_vals:
                        if not isinstance(s, str) or s == '':
                            new_vals.append(float('nan'))
                        else:
                            candidate = s.replace(',', '.') if (accept_euro and _EURO_DECIMAL_RE.match(s)) else s
                            try:
                                new_vals.append(float(candidate))
                            except ValueError:
                                new_vals.append(float('nan'))
                    self._values = new_vals
                else:
                    self._values = [
                        float('nan') if (v == MISSING_INT or (isinstance(v, float) and math.isnan(v))) else float(v)
                        for v in old_raw_vals
                    ]
            elif target_data == DataType.TEXT and target_measure == MeasureType.ID:
                self._values = [
                    '' if (s == '' or s == MISSING_INT or (isinstance(s, float) and math.isnan(s))) else str(s)
                    for s in old_display_vals
                ]
            elif target_data == DataType.TEXT:
                self._values = [MISSING_INT for _ in old_display_vals]
                for idx, val in enumerate(old_display_vals):
                    if val in ('', MISSING_INT) or (isinstance(val, float) and math.isnan(val)):
                        continue
                    self.set_value(idx, str(val), initing=True)
            else:
                new_ints: list[Any] = []
                for idx, v in enumerate(old_raw_vals):
                    if old_data_type == DataType.TEXT:
                        s = old_display_vals[idx]
                        try:
                            new_ints.append(int(s) if s not in ('', None) else MISSING_INT)
                        except (TypeError, ValueError):
                            new_ints.append(MISSING_INT)
                    elif isinstance(v, float) and math.isnan(v):
                        new_ints.append(MISSING_INT)
                    elif v in ('', MISSING_INT, None):
                        new_ints.append(MISSING_INT)
                    else:
                        new_ints.append(int(v))
                self._values = new_ints
        elif measure_type is not None and measure_type != MeasureType.NONE:
            self._measure_type = measure_type

        if levels is not None:
            self.set_levels(levels)
        self.determine_dps()

    def should_treat_as_missing(self, index: int) -> bool:
        v = self._values[index]
        if self._data_type == DataType.DECIMAL:
            return isinstance(v, float) and math.isnan(v)
        if self._data_type == DataType.TEXT and self._measure_type == MeasureType.ID:
            return v == ''
        return v == MISSING_INT


class DataSet:
    def __init__(self):
        self._columns: list[Column] = []
        self._row_count = 0
        self._next_col_id = 1
        self._weights = 0

    @staticmethod
    def create(mm: MemoryMap) -> DataSet:
        ds = DataSet()
        mm.dataset = ds
        return ds

    @staticmethod
    def retrieve(mm: MemoryMap) -> DataSet:
        if mm.dataset is None:
            mm.dataset = DataSet()
        return mm.dataset

    def attach(self, read_only: bool = False) -> None:
        _ = read_only

    def detach(self) -> None:
        pass

    def __getitem__(self, index_or_name: int | str) -> Column:
        if isinstance(index_or_name, int):
            return self._columns[index_or_name]
        if isinstance(index_or_name, str):
            for col in self._columns:
                if col.name == index_or_name:
                    return col
            raise KeyError(index_or_name)
        raise ValueError(index_or_name)

    def __iter__(self):
        return iter(self._columns)

    def append_column(self, name: str, import_name: str = '') -> Column:
        col = Column(self, self._next_col_id, name, import_name)
        self._next_col_id += 1
        self._columns.append(col)
        return col

    def insert_column(self, index: int, name: str, import_name: str = '') -> Column:
        col = Column(self, self._next_col_id, name, import_name)
        self._next_col_id += 1
        self._columns.insert(index, col)
        return col

    def set_row_count(self, count: int) -> None:
        self._row_count = int(count)
        for col in self._columns:
            col._resize(self._row_count)

    def insert_rows(self, row_start: int, row_end: int) -> None:
        n = row_end - row_start + 1
        for col in self._columns:
            for i in range(n):
                col._values.insert(row_start + i, col._missing_sentinel())
        self._row_count += n

    def delete_rows(self, row_start: int, row_end: int) -> None:
        for col in self._columns:
            del col._values[row_start:row_end + 1]
        self._row_count = max(0, self._row_count - (row_end - row_start + 1))

    def delete_columns(self, col_start: int, col_end: int) -> None:
        del self._columns[col_start:col_end + 1]

    def is_row_filtered(self, index: int) -> bool:
        for col in self._columns:
            if col.column_type == ColumnType.FILTER and col.active:
                if index < col.row_count and col.raw(index) == 0:
                    return True
        return False

    @property
    def row_count(self) -> int:
        return self._row_count

    @property
    def row_count_ex_filtered(self) -> int:
        return sum(1 for idx in range(self._row_count) if not self.is_row_filtered(idx))

    @property
    def column_count(self) -> int:
        return len(self._columns)

    @property
    def weights(self) -> int:
        return self._weights

    def set_weights(self, weights_id: int) -> None:
        self._weights = int(weights_id)

    def get_index_ex_filtered(self, index: int) -> int:
        unfiltered = [i for i in range(self._row_count) if not self.is_row_filtered(i)]
        if index < len(unfiltered):
            return unfiltered[index]
        return index - len(unfiltered) + self._row_count

    def get_indices_ex_filtered(self, row_start: int, row_count: int) -> list[int]:
        return [self.get_index_ex_filtered(i) for i in range(row_start, row_start + row_count)]

    def refresh_filter_state(self) -> None:
        pass

    def set_values(self, columns: Any, row_offset: int, values: Any) -> None:
        if isinstance(columns, (int, str)):
            columns = [columns]
        for idx, col_ref in enumerate(columns):
            self[col_ref].set_values(row_offset, values[idx])

    def get_values(self, columns: Any, row_offset: int, n_rows: int) -> list[list[Any]]:
        if isinstance(columns, (int, str)):
            columns = [columns]
        return [self[col_ref].get_values(row_offset, n_rows) for col_ref in columns]


def ensure_core_loaded() -> bool:
    """Populate ``jamovi.core`` if the native Cython module is not built.

    Returns ``True`` when using the pure-Python fallback, ``False`` when the
    compiled C++ extension is active.
    """
    import jamovi.core as core_mod  # pylint: disable=import-outside-toplevel

    if hasattr(core_mod, 'DataSet') and hasattr(core_mod, 'Dirs'):
        return False

    core_mod.DataType = DataType
    core_mod.MeasureType = MeasureType
    core_mod.ColumnType = ColumnType
    core_mod.Dirs = Dirs
    core_mod.MemoryMap = MemoryMap
    core_mod.Column = Column
    core_mod.DataSet = DataSet
    core_mod.PlatformInfo = PlatformInfo
    return True
