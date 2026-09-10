import { describe, expect, it } from "vitest"
import { deriveDisplayName, normaliseFields } from "./fields"

describe("normaliseFields", () => {
  it("trims values and labels", () => {
    expect(normaliseFields([{ kind: "phone", label: "  mobile ", value: " 555 " }])).toEqual([
      {
        kind: "phone",
        label: "mobile",
        value: "555",
        valueDate: null,
        valueHasYear: true,
        position: 0,
      },
    ])
  })

  // Edit forms submit the empty row a user added and never filled in.
  it("drops blank values", () => {
    const fields = normaliseFields([
      { kind: "phone", value: "555" },
      { kind: "phone", value: "   " },
      { kind: "email", value: "" },
    ])
    expect(fields.map((f) => f.value)).toEqual(["555"])
  })

  it("turns a blank label into null rather than an empty string", () => {
    expect(normaliseFields([{ kind: "phone", label: "  ", value: "555" }])[0].label).toBeNull()
  })

  it("numbers positions densely and separately per kind", () => {
    const fields = normaliseFields([
      { kind: "phone", value: "1" },
      { kind: "email", value: "a@b.c" },
      { kind: "phone", value: "2" },
    ])
    expect(fields.map((f) => [f.kind, f.position])).toEqual([
      ["phone", 0],
      ["email", 0],
      ["phone", 1],
    ])
  })

  it("keeps a typed date only on a date field", () => {
    const fields = normaliseFields([
      { kind: "date", label: "Met", value: "Met", valueDate: "2019-06-01", valueHasYear: true },
      { kind: "phone", value: "555", valueDate: "2019-06-01", valueHasYear: false },
    ])
    expect(fields[0].valueDate).toBe("2019-06-01")
    expect(fields[1].valueDate).toBeNull()
    expect(fields[1].valueHasYear).toBe(true)
  })
})

describe("deriveDisplayName", () => {
  it("joins the name parts that are present", () => {
    expect(deriveDisplayName({ givenName: "Asha", familyName: "Patel" })).toBe("Asha Patel")
    expect(deriveDisplayName({ familyName: "Patel" })).toBe("Patel")
    expect(deriveDisplayName({ givenName: "Asha", middleName: "R", familyName: "Patel" })).toBe(
      "Asha R Patel",
    )
  })

  it("falls back to the nickname, then the organization", () => {
    expect(deriveDisplayName({ nickname: "Bunty", organization: "Acme" })).toBe("Bunty")
    expect(deriveDisplayName({ organization: "Acme" })).toBe("Acme")
  })

  // A number saved before you knew whose it was is a real contact.
  it("falls back to the first field value", () => {
    expect(deriveDisplayName({ fields: [{ kind: "phone", value: "555" }] })).toBe("555")
  })

  it("is null when there is nothing at all to show", () => {
    expect(deriveDisplayName({})).toBeNull()
    expect(
      deriveDisplayName({ givenName: "   ", fields: [{ kind: "phone", value: " " }] }),
    ).toBeNull()
  })
})
