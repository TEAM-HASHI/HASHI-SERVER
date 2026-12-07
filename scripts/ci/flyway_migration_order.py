"""PR이 추가한 Flyway versioned migration이 base 브랜치 최신 상태보다 뒤 번호인지 검사한다.

Flyway 설정이 out-of-order=false, validate-on-migrate=true라서 base에 이미 더 높은 버전이
적용된 뒤 낮은 버전이 들어오면 앱 기동이 실패한다. CI는 빈 DB에 순서대로 적용하므로
마이그레이션 테스트만으로는 이 상황을 잡지 못한다.

사용법: python3 flyway_migration_order.py <base-ref> <head-ref> [--protect-existing]
  base-ref  비교 기준(예: origin/develop). 실행 시점의 최신 base를 넣는다.
  head-ref  PR head 커밋.
  --protect-existing  base에 있는 migration의 내용·파일명 변경도 실패로 본다
                      (develop/main처럼 머지된 migration만 있는 base에 사용).
"""
from __future__ import annotations

import re
import subprocess
import sys

MIGRATION_ROOT = "src/main/resources/db/migration"
VERSIONED = re.compile(r"^V(.+?)__.+\.sql$")


def normalize_version(raw_version: str) -> tuple[int, ...]:
    parts = re.split(r"[._]", raw_version)
    if not parts or any(not part.isdigit() for part in parts):
        raise ValueError(f"지원하지 않는 Flyway 버전 형식: {raw_version}")
    normalized = [int(part) for part in parts]
    while len(normalized) > 1 and normalized[-1] == 0:
        normalized.pop()
    return tuple(normalized)


def format_version(version: tuple[int, ...]) -> str:
    return ".".join(map(str, version))


def versioned_migrations(entries: dict[str, str]) -> dict[tuple[int, ...], tuple[str, str]]:
    """경로 → blob id 목록을 버전 → (경로, blob id)로 바꾼다. 중복 버전은 별도 단계가 검사한다."""
    result: dict[tuple[int, ...], tuple[str, str]] = {}
    for path, blob in entries.items():
        match = VERSIONED.match(path.rsplit("/", 1)[-1])
        if match:
            result[normalize_version(match.group(1))] = (path, blob)
    return result


def find_violations(
    base: dict[str, str], head: dict[str, str], protect_existing: bool
) -> list[str]:
    base_versions = versioned_migrations(base)
    head_versions = versioned_migrations(head)
    errors: list[str] = []

    if protect_existing:
        for version, (path, blob) in sorted(head_versions.items()):
            if version in base_versions and base_versions[version] != (path, blob):
                base_path = base_versions[version][0]
                errors.append(
                    f"{path}: base의 V{format_version(version)}({base_path})과 내용이나 파일명이 다릅니다. "
                    f"머지된 migration은 고치지 말고 새 버전을 추가하세요. 새 migration이라면 "
                    f"V{format_version(next_version(max(base_versions)))} 이상으로 번호를 바꾸세요."
                )

    if not base_versions:
        return errors
    base_max = max(base_versions)
    for version, (path, _) in sorted(head_versions.items()):
        if version not in base_versions and version <= base_max:
            errors.append(
                f"{path}: V{format_version(version)}은 base 최신 버전 V{format_version(base_max)}보다 "
                f"크지 않습니다. 머지 직전에 V{format_version(next_version(base_max))} 이상으로 번호를 바꾸세요."
            )
    return errors


def next_version(version: tuple[int, ...]) -> tuple[int, ...]:
    return (version[0] + 1,)


def list_tree(ref: str) -> dict[str, str]:
    output = subprocess.run(
        ["git", "ls-tree", "-r", ref, "--", MIGRATION_ROOT],
        check=True,
        capture_output=True,
        text=True,
    ).stdout
    entries: dict[str, str] = {}
    for line in output.splitlines():
        meta, path = line.split("\t", 1)
        entries[path] = meta.split()[2]
    return entries


def main(argv: list[str]) -> int:
    args = [arg for arg in argv if not arg.startswith("--")]
    if len(args) != 2:
        print(__doc__)
        return 2
    base_ref, head_ref = args
    errors = find_violations(list_tree(base_ref), list_tree(head_ref), "--protect-existing" in argv)
    if errors:
        print("Flyway migration 순서 검사 실패:")
        for error in errors:
            print(f"- {error}")
        return 1
    print(f"Flyway migration 순서 검사 통과 (base: {base_ref})")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
