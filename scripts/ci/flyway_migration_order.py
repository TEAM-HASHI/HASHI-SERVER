"""PR이 추가한 Flyway versioned migration이 base 브랜치 최신 상태보다 뒤 번호인지 검사한다.

Flyway 설정이 out-of-order=false, validate-on-migrate=true라서 base에 이미 더 높은 버전이
적용된 뒤 낮은 버전이 들어오면 앱 기동이 실패한다. CI는 빈 DB에 순서대로 적용하므로
마이그레이션 테스트만으로는 이 상황을 잡지 못한다.

사용법: python3 flyway_migration_order.py <base-ref> <head-ref> [--protect-existing]
  base-ref  비교 기준. PR 검사에서는 실행 시점의 최신 base(예: origin/develop),
            develop 배포 전 검사에서는 마지막으로 배포에 성공한 커밋을 넣는다.
  head-ref  PR head 커밋 또는 이번에 배포할 커밋.
  --protect-existing  base에 있는 migration의 내용 변경도 실패로 본다
                      (develop/main처럼 머지된 migration만 있는 base에 사용).
  --check-deleted     base에 있는 migration이 head에 없으면 실패로 본다. base가 이미 배포된
                      커밋일 때만 쓴다. 뒤처진 PR head에는 쓰지 않는다.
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


def versioned_migrations(
    entries: dict[str, str], errors: list[str]
) -> dict[tuple[int, ...], tuple[str, str]]:
    """경로 → blob id 목록을 버전 → (경로, blob id)로 바꾼다. 같은 트리 안의 중복 버전은 errors에 넣는다."""
    result: dict[tuple[int, ...], tuple[str, str]] = {}
    for path, blob in entries.items():
        match = VERSIONED.match(path.rsplit("/", 1)[-1])
        if not match:
            continue
        try:
            version = normalize_version(match.group(1))
        except ValueError as error:
            errors.append(f"{path}: {error}")
            continue
        if version in result:
            errors.append(
                f"{path}: 같은 트리에 V{format_version(version)}({result[version][0]})이 이미 있습니다."
            )
            continue
        result[version] = (path, blob)
    return result


def base_files_by_version(entries: dict[str, str]) -> dict[tuple[int, ...], dict[str, str]]:
    """base 트리의 버전 → {경로: blob id}. base에 이미 같은 버전이 둘 이상 있어도(과거 V52 중복처럼) 모두 기억해,
    그중 하나를 새 번호로 옮기는 복구 PR이 남은 파일 때문에 실패하지 않게 한다."""
    result: dict[tuple[int, ...], dict[str, str]] = {}
    for path, blob in entries.items():
        match = VERSIONED.match(path.rsplit("/", 1)[-1])
        if not match:
            continue
        try:
            version = normalize_version(match.group(1))
        except ValueError:
            continue
        result.setdefault(version, {})[path] = blob
    return result


def find_violations(
    base: dict[str, str],
    head: dict[str, str],
    protect_existing: bool,
    check_deleted: bool = False,
) -> list[str]:
    errors: list[str] = []
    # base 쪽 중복·형식 문제는 이 변경의 책임이 아니므로 알리지 않는다. head 쪽만 알린다.
    base_versions = base_files_by_version(base)
    head_versions = versioned_migrations(head, errors)
    if not base_versions:
        return errors
    base_max = max(base_versions)
    suggestion = f"V{format_version(next_version(base_max))}"

    for version, (path, blob) in sorted(head_versions.items()):
        if version not in base_versions:
            if version <= base_max:
                errors.append(
                    f"{path}: V{format_version(version)}은 base 최신 버전 V{format_version(base_max)}보다 "
                    f"크지 않습니다. 머지 직전에 {suggestion} 이상으로 번호를 바꾸세요."
                )
            continue
        base_files = base_versions[version]
        if path not in base_files:
            # 파일명이 다르면 같은 번호를 쓰는 다른 migration이다. 스택 PR에서도 충돌이다.
            base_paths = ", ".join(sorted(base_files))
            errors.append(
                f"{path}: base에 같은 버전 V{format_version(version)}({base_paths})이 이미 있습니다. "
                f"새 migration이면 {suggestion} 이상으로 번호를 바꾸세요."
            )
        elif protect_existing and base_files[path] != blob:
            errors.append(
                f"{path}: 이미 머지된 migration의 내용이 바뀌었습니다. "
                f"되돌리고 변경은 {suggestion} 이상의 새 migration으로 추가하세요."
            )

    if check_deleted:
        for version, base_files in sorted(base_versions.items()):
            if version not in head_versions:
                base_path = ", ".join(sorted(base_files))
                errors.append(
                    f"{base_path}: 이미 머지된 migration V{format_version(version)}이 삭제되었습니다. "
                    f"적용된 DB에서 validate가 실패하므로 되돌리세요."
                )
    return errors


def next_version(version: tuple[int, ...]) -> tuple[int, ...]:
    return (version[0] + 1,)


def list_tree(ref: str) -> dict[str, str]:
    output = subprocess.run(
        ["git", "ls-tree", "-r", "-z", ref, "--", MIGRATION_ROOT],
        check=True,
        capture_output=True,
    ).stdout.decode("utf-8")
    entries: dict[str, str] = {}
    for line in filter(None, output.split("\0")):
        meta, path = line.split("\t", 1)
        entries[path] = meta.split()[2]
    return entries


def main(argv: list[str]) -> int:
    args = [arg for arg in argv if not arg.startswith("--")]
    if len(args) != 2:
        print(__doc__)
        return 2
    base_ref, head_ref = args
    for ref in (base_ref, head_ref):
        resolved = subprocess.run(
            ["git", "rev-parse", "--verify", "--quiet", f"{ref}^{{commit}}"],
            capture_output=True,
        )
        if resolved.returncode != 0:
            print(f"Flyway migration 순서 검사 실패: 커밋 {ref}을 찾을 수 없습니다.")
            return 1
    errors = find_violations(
        list_tree(base_ref),
        list_tree(head_ref),
        protect_existing="--protect-existing" in argv,
        check_deleted="--check-deleted" in argv,
    )
    if errors:
        print("Flyway migration 순서 검사 실패:")
        for error in errors:
            print(f"- {error}")
        return 1
    print(f"Flyway migration 순서 검사 통과 (base: {base_ref})")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
