"""Unit tests for CLI helpers and backend selection."""

from __future__ import annotations

import json
from unittest.mock import MagicMock, patch

from android_control.cli import get_backend


def test_get_backend_explicit_driver():
    assert get_backend("a11y") == "daemon"
    assert get_backend("adb") == "adb"


def test_get_backend_adb_mode_with_retry(tmp_path):
    mock_socket = tmp_path / "control.sock"
    mock_socket.touch()
    mock_state = tmp_path / "state.json"
    mock_state.write_text(
        json.dumps(
            {
                "device_info": {"mode": "adb"},
                "adb_port": 55555,
            }
        )
    )

    with (
        patch("android_control.cli.SOCKET_PATH", mock_socket),
        patch("android_control.cli.STATE_PATH", mock_state),
        patch("android_control.cli.AdbDriver") as mock_adb_driver_cls,
        patch("android_control.cli.time.sleep") as mock_sleep,
    ):
        mock_driver_instance = MagicMock()
        # First call False, second call True
        mock_driver_instance.is_connected.side_effect = [False, True]
        mock_adb_driver_cls.return_value = mock_driver_instance

        backend = get_backend()
        assert backend == "adb"
        assert mock_driver_instance.is_connected.call_count == 2
        mock_sleep.assert_called_once_with(0.2)


def test_get_backend_adb_mode_fallback_when_never_connected(tmp_path):
    mock_socket = tmp_path / "control.sock"
    mock_socket.touch()
    mock_state = tmp_path / "state.json"
    mock_state.write_text(
        json.dumps(
            {
                "device_info": {"mode": "adb"},
                "adb_port": 55555,
            }
        )
    )

    with (
        patch("android_control.cli.SOCKET_PATH", mock_socket),
        patch("android_control.cli.STATE_PATH", mock_state),
        patch("android_control.cli.AdbDriver") as mock_adb_driver_cls,
        patch("android_control.cli.time.sleep") as mock_sleep,
    ):
        mock_driver_instance = MagicMock()
        mock_driver_instance.is_connected.return_value = False
        mock_adb_driver_cls.return_value = mock_driver_instance

        backend = get_backend()
        # Still returns "adb" as requested by device mode
        assert backend == "adb"
        assert mock_driver_instance.is_connected.call_count == 10
        assert mock_sleep.call_count == 10


def test_get_backend_accessibility_mode(tmp_path):
    mock_socket = tmp_path / "control.sock"
    mock_socket.touch()
    mock_state = tmp_path / "state.json"
    mock_state.write_text(
        json.dumps(
            {
                "device_info": {"mode": "accessibility"},
            }
        )
    )

    with (
        patch("android_control.cli.SOCKET_PATH", mock_socket),
        patch("android_control.cli.STATE_PATH", mock_state),
    ):
        assert get_backend() == "daemon"


def test_get_backend_no_session_adb_connected(tmp_path):
    non_existent_sock = tmp_path / "absent.sock"
    with (
        patch("android_control.cli.SOCKET_PATH", non_existent_sock),
        patch("android_control.cli.AdbDriver") as mock_adb_driver_cls,
    ):
        mock_driver_instance = MagicMock()
        mock_driver_instance.is_connected.return_value = True
        mock_adb_driver_cls.return_value = mock_driver_instance

        assert get_backend() == "adb"


def test_get_backend_no_session_no_adb(tmp_path):
    non_existent_sock = tmp_path / "absent.sock"
    with (
        patch("android_control.cli.SOCKET_PATH", non_existent_sock),
        patch("android_control.cli.AdbDriver") as mock_adb_driver_cls,
    ):
        mock_driver_instance = MagicMock()
        mock_driver_instance.is_connected.return_value = False
        mock_adb_driver_cls.return_value = mock_driver_instance

        assert get_backend() == "none"
