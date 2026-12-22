# Q25 50 MP sensor driver, LineageOS 24 kernel

Rebuilds `imgsensor_isp6s.ko` for kernel `5.10.198-gd2ef5045bfc1` with the 50 MP capture mode of
[bellhopsw/q25-50mp](https://github.com/bellhopsw/q25-50mp) (GPL-2.0).

- Source: LineageOS/android_kernel_xelex_mt6789 at `d2ef5045bfc199f1b2326b859b4386c243c5533c`
- Compiler: AOSP clang r596125 (22.0.2), the one that built the phone's kernel
- `kernel.config`: `/proc/config.gz` of that kernel
- `vmlinux.symvers`: checksums of the imported symbols, read from the stock driver, so only this module has to be built
- `50mp.patch`: the upstream patch, moved to this source (same added and removed lines)

`build.yml` is a GitHub Actions workflow (it expects these files at the root of its repository). It builds two variants. `stock` has no patch and must match the driver shipped in the ROM: that is the
proof that source, compiler and configuration are right. `50mp` is the same build plus the patch.

The `50mp` output is `app/src/main/assets/hotfixes/camera_50mp/imgsensor_isp6s.clang22.ko`. The `stock` output matched the
ROM's driver in everything but one function out of 343, where the ROM's compiler loads a constant that ours already has
in a register; the result is the same.

The older `imgsensor_isp6s.clang12.ko` is the driver released by bellhopsw/q25-50mp, with its source in that repository.
