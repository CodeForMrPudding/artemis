"""Generates math's kernels for 512, 256 and 128 bits (DES-003, CR-008) from one template, so all
three keep the fixed shape of ADR-014. PlainKernel and DoubleKernel are written by hand.

Run from the repository root:  python tools/math-kernels/generate.py math/src/main/java/io/artemis/math
Then run `gradlew :math:test`: TST-003 U-1 checks every width against the plain version, bit for bit."""
import sys
out = sys.argv[1]
HDR = "package io.artemis.math;\n\nimport java.lang.foreign.MemorySegment;\n"
TERMS = {
    "dot": ("a * b", "dot product"),
    "squaredL2": ("(a - b) * (a - b)", "sum of squared differences"),
    "manhattan": ("Math.abs(a - b)", "sum of absolute differences"),
}

def tree(var, n, typ):
    lines = []
    w = n // 2
    while w >= 1:
        for j in range(w):
            lines.append(f"        {var}{j} += {var}{j + w};")
        w //= 2
    return lines

def vector(bits):
    W = bits // 32
    R = 32 // W
    cls = f"Kernel{bits}"
    sp = f"FloatVector.SPECIES_{bits}"
    vterm = {"dot": "va.mul(vb)", "squaredL2": "va.sub(vb).mul(va.sub(vb))", "manhattan": "va.sub(vb).abs()"}
    b = ["package io.artemis.math;\n", "import java.lang.foreign.MemorySegment;", "import java.nio.ByteOrder;",
         "import jdk.incubator.vector.FloatVector;", "import jdk.incubator.vector.VectorMask;",
         "import jdk.incubator.vector.VectorSpecies;\n",
         f"/**\n * The kernels of DES-003 for {bits}-bit registers: {R} registers of {W} lanes. Register k holds\n * lanes k * {W} to k * {W} + {W - 1}. Terms are {{@code mul}} then {{@code add}}, never {{@code fma}}. The steps of the\n * tree that join whole registers run on registers, the rest on single lanes, so the bits equal\n * {{@link PlainKernel}} (ADR-014).\n *\n * <p>Components after the last group of 32 are loaded with a mask, so the lanes past them add\n * +0.0. A lane starts at +0.0 and can never become −0.0, so adding +0.0 leaves its bits as the\n * plain version's. Generated for CR-008.\n */",
         f"final class {cls} implements Kernel {{\n",
         f"    private static final VectorSpecies<Float> S = {sp};\n",
         "    @Override\n    public String name() {\n        return \"" + str(bits) + "\";\n    }\n"]
    for name, (expr, what) in TERMS.items():
        b.append("    @Override")
        b.append(f"    public float {name}(float[] q, MemorySegment segment, long offset, int n) {{")
        b.append("        FloatVector " + ", ".join(f"r{k} = FloatVector.zero(S)" if k == 0 else f"r{k} = r0" for k in range(R)) + ";")
        b.append("        FloatVector va;\n        FloatVector vb;")
        b.append("        int full = n & ~31;")
        b.append("        for (int i = 0; i < full; i += 32) {")
        for k in range(R):
            b.append(f"            va = FloatVector.fromArray(S, q, i + {k * W});")
            b.append(f"            vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (i + {k * W}), ByteOrder.LITTLE_ENDIAN);")
            b.append(f"            r{k} = r{k}.add({vterm[name]});")
        b.append("        }")
        b.append("        int rest = n - full;")
        b.append("        if (rest > 0) {")
        for k in range(R):
            b.append(f"            if (rest > {k * W}) {{")
            b.append(f"                VectorMask<Float> m = S.indexInRange({k * W}, rest);")
            b.append(f"                va = FloatVector.fromArray(S, q, full + {k * W}, m);")
            b.append(f"                vb = FloatVector.fromMemorySegment(S, segment, offset + 4L * (full + {k * W}), ByteOrder.LITTLE_ENDIAN, m);")
            b.append(f"                r{k} = r{k}.add({vterm[name]});")
            b.append("            }")
        b.append("        }")
        # register-level tree: w = 16 .. W
        w = 16
        regs = R
        while w >= W:
            half = w // W  # number of registers in the lower half
            for j in range(half):
                b.append(f"        r{j} = r{j}.add(r{j + half});")
            w //= 2
        b.append("        " + "; ".join(f"float l{j} = r0.lane({j})" for j in range(W)) + ";")
        b.extend(tree("l", W, "float"))
        b.append("        return l0;\n    }\n")
    b.append("}\n")
    open(f"{out}/{cls}.java", "w", encoding="utf-8").write("\n".join(b))

for bits in (512, 256, 128):
    vector(bits)
print("ok")
