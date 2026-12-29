#!/usr/bin/env python3
"""Prepare an exact AGP9.5.3/Gradle9.6.1 candidate; no plugin execution."""
import argparse,json,shutil,sys
from pathlib import Path
import prepare
from run_agp9 import DIST_SHA

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--repo",type=Path,required=True)
    p.add_argument("--commit",required=True)
    p.add_argument("--out",type=Path,required=True)
    p.add_argument("--reader-cache",type=Path,required=True)
    p.add_argument("--version-code",type=int,required=True)
    p.add_argument("--version-name",required=True)
    a=p.parse_args()
    out=a.out.resolve()
    prepare.prepare(a.repo.resolve(),a.commit,out,a.reader_cache.resolve(),a.version_code,a.version_name)
    project=out/"build-parity"
    # Existing app Java, XML, manifest and reader resources are unchanged.
    # These candidate DSL files have not yet been executed against AGP9.
    for name in ("settings.gradle","build.gradle"):
        path=project/name; text=path.read_text()
        prepare.require("8.13.2" in text,"unexpected base parity DSL")
        path.write_text(text.replace("8.13.2","9.5.3"))
    for name in ("prepare_agp9.py","run_agp9.py","test_agp9_guard.py"):
        shutil.copyfile(Path(__file__).resolve().parent/name,project/name)
    provenance_path=project/"candidate-provenance.json"
    provenance=json.loads(provenance_path.read_text())
    provenance.update({"agp_version":"9.5.3","gradle_version":"9.6.1",
                       "gradle_distribution_sha256":DIST_SHA,
                       "status":"PREPARED_ONLY_AGP9_REVIEW_REQUIRED"})
    provenance["build_inputs"]={str(f.relative_to(project)):prepare.sha(f.read_bytes())
                                 for f in sorted(project.iterdir()) if f.is_file() and f!=provenance_path}
    provenance_path.write_text(json.dumps(provenance,sort_keys=True,indent=2)+"\n")
    print("AGP9 profile prepared only. No Gradle app plugin executed; independent review and namespace required.")
if __name__=="__main__":
    try:main()
    except (ValueError,OSError) as exc:sys.exit("AGP9 preparation failed: "+str(exc))
